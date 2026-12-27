"""Upload compiled artifacts to the vendor-issued URL; never print that URL."""
import http.client
import json
import os
import pathlib
import re
import sys
import tempfile
import time
import urllib.parse
import zipfile
import subprocess
import xml.etree.ElementTree as ET

ALLOWED = {'app.jar', 'user', 'console', 'Dockerfile', '.dockerignore', 'nginx.conf', 'entrypoint.sh'}
SOURCE_ALLOWED = {'backend', 'user', 'console', 'Dockerfile', '.dockerignore', 'nginx.conf', 'entrypoint.sh', 'ocr-models.json', 'tessdata.sha256', 'frontend-cache.sha256'}


def upload_target(value):
    target = urllib.parse.urlsplit(value)
    host = target.hostname or ''
    if (target.scheme != 'https' or target.username or target.password or target.fragment
            or target.port not in (None, 443)
            or not any(host.endswith(suffix) for suffix in ('.cloudbase.net', '.myqcloud.com'))):
        raise ValueError('CloudBase returned an unexpected upload destination')
    return target


def curl_upload_once(filename, info, timeout=300):
    upload_target(info['UploadUrl'])
    def quoted(value):
        return '"' + value.replace('\\', '\\\\').replace('"', '\\"').replace('\r', '\\r').replace('\n', '\\n') + '"'
    settings = ['url = ' + quoted(info['UploadUrl'])]
    for item in info.get('UploadHeaders', []):
        if any(character in item['Key'] + item['Value'] for character in '\r\n'):
            raise ValueError('Unexpected upload header')
        settings.append('header = ' + quoted(item['Key'] + ': ' + item['Value']))
    with tempfile.TemporaryDirectory(prefix='campus-upload-response-') as temporary:
        response_file = pathlib.Path(temporary, 'response.xml')
        result = subprocess.run(['curl', '--config', '-', '--upload-file', str(filename), '--request', 'PUT', '--silent', '--show-error',
                                 '--connect-timeout', '15', '--max-time', str(timeout), '--output', str(response_file),
                                 '--write-out', '%{http_code} %{size_upload} %{speed_upload} %{time_total} %{http_version}'],
                                input='\n'.join(settings)+'\n', text=True, capture_output=True, timeout=timeout+5)
        values = result.stdout.strip().split()
        status = int(values[0]) if values and values[0].isdigit() else 0
        code = ''
        if response_file.exists():
            try:
                code = ET.fromstring(response_file.read_bytes()[:65536]).findtext('Code') or ''
            except ET.ParseError:
                pass
        if not re.fullmatch('[A-Za-z0-9_.-]{0,80}', code):
            code = 'REDACTED'
        return {'returnCode': result.returncode, 'httpStatus': status, 'cosErrorCode': code,
                'bytes': float(values[1]) if len(values)>1 else 0,
                'bytesPerSecond': float(values[2]) if len(values)>2 else 0,
                'seconds': float(values[3]) if len(values)>3 else 0,
                'httpVersion': values[4] if len(values)>4 else ''}


def archive(source, destination):
    root = pathlib.Path(source).resolve()
    items = {item.name for item in root.iterdir()}
    if items != ALLOWED and items != SOURCE_ALLOWED:
        raise ValueError('Compiled upload whitelist does not match')
    with zipfile.ZipFile(destination, 'w', compression=zipfile.ZIP_DEFLATED, compresslevel=1) as output:
        for current, directories, files in os.walk(root, followlinks=False):
            for name in directories + files:
                item = pathlib.Path(current, name)
                if item.is_symlink():
                    raise ValueError('Symlinks are not permitted in the upload')
                if re.search(r'^(\.env(?:\..*)?|local\.ps1|mysql\.env|credentials\.json)$|\.(pem|key)$', name, re.I):
                    raise ValueError('Private configuration is not permitted in the upload')
            for name in files:
                item = pathlib.Path(current, name)
                output.write(item, item.relative_to(root).as_posix())


class ProgressFile:
    def __init__(self, source, total, started):
        self.source, self.total, self.started = source, total, started
        self.sent, self.reported = 0, 0

    def read(self, count):
        if time.monotonic() - self.started > 300:
            raise TimeoutError('Upload attempt exceeded its time limit')
        data = self.source.read(count)
        self.sent += len(data)
        if self.sent - self.reported >= 1024 * 1024 or not data:
            print(f'Upload sent {self.sent // (1024 * 1024)}/{self.total // (1024 * 1024)} MiB.', flush=True)
            self.reported = self.sent
        return data


def upload(filename, info):
    target = upload_target(info['UploadUrl'])
    size = pathlib.Path(filename).stat().st_size
    if not 0 < size <= 250 * 1024 * 1024:
        raise ValueError('Compiled archive exceeds the deployment size limit')
    headers = {item['Key']: item['Value'] for item in info.get('UploadHeaders', [])}
    headers = {key: value for key, value in headers.items() if key.lower() != 'content-length'}
    headers['Content-Length'] = str(size)
    request_path = urllib.parse.urlunsplit(('', '', target.path or '/', target.query, ''))
    for attempt in range(1, 4):
        print(f'Uploading release archive, attempt {attempt}/3 ({size / (1024 * 1024):.2f} MiB).', flush=True)
        connection = http.client.HTTPSConnection(target.hostname, 443, timeout=45)
        try:
            with open(filename, 'rb') as source:
                connection.request('PUT', request_path, body=ProgressFile(source, size, time.monotonic()), headers=headers)
                response = connection.getresponse()
                status = response.status
                # Error bodies and headers can contain signed URLs or credentials. Do not display them.
                response_body = response.read(65536)
            if 200 <= status < 300:
                print('CloudBase accepted the compiled archive.', flush=True)
                return
            code = ''
            try:
                code = ET.fromstring(response_body).findtext('Code') or ''
            except ET.ParseError:
                pass
            if not re.fullmatch('[A-Za-z0-9_.-]{0,80}', code):
                code = 'REDACTED'
            print(json.dumps({'uploadHttpStatus': status, 'cosErrorCode': code}), flush=True)
            if status not in (408, 429) and status < 500 and code not in ('RequestTimeout', 'SlowDown', 'InternalError', 'ServiceUnavailable'):
                raise ValueError('CloudBase rejected the upload; no deployment was submitted')
        except (OSError, http.client.HTTPException):
            print('Upload connection failed or timed out; no raw network details were printed.', flush=True)
        finally:
            connection.close()
        if attempt < 3:
            time.sleep(5)
    raise ValueError('Compiled archive upload did not complete; no deployment was submitted')


def main():
    info = json.load(sys.stdin)
    upload_target(info['UploadUrl'])
    with tempfile.TemporaryDirectory(prefix='campus-upload-') as temporary:
        filename = pathlib.Path(temporary, 'campus.zip')
        print('Archiving the validated release context.', flush=True)
        archive(sys.argv[1], filename)
        upload(filename, info)


if __name__ == '__main__':
    try:
        main()
    except Exception:
        # Do not attach exception objects: HTTP errors may include the private signed URL.
        print('Compiled upload failed. Check the safe stage and HTTP status messages above.', flush=True)
        sys.exit(1)
