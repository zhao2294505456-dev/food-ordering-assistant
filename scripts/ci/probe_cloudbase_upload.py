"""Upload a harmless tiny ZIP without submitting a build or deployment."""
import http.client
import io
import json
import re
import sys
import time
import urllib.parse
import xml.etree.ElementTree as ET
import zipfile
import os
import pathlib
import tempfile

from upload_cloudbase import upload_target, curl_upload_once


def main():
    info = json.load(sys.stdin)
    target = upload_target(info['UploadUrl'])
    buffer = io.BytesIO()
    with zipfile.ZipFile(buffer, 'w') as archive:
        archive.writestr('connectivity-check.txt', 'CloudBase CI connectivity test only; not a release.')
    body = buffer.getvalue()
    headers = {item['Key']: item['Value'] for item in info.get('UploadHeaders', [])}
    headers['Content-Length'] = str(len(body))
    connection = http.client.HTTPSConnection(target.hostname, 443, timeout=10)
    started = time.monotonic()
    try:
        connection.request('PUT', urllib.parse.urlunsplit(('', '', target.path, target.query, '')), body=body, headers=headers)
        response = connection.getresponse()
        content = response.read(65536)
        code = ''
        try:
            code = ET.fromstring(content).findtext('Code') or ''
        except ET.ParseError:
            pass
        if not re.fullmatch('[A-Za-z0-9_.-]{0,80}', code):
            code = 'REDACTED'
        print(json.dumps({'status': response.status, 'cosErrorCode': code, 'bytes': len(body), 'seconds': round(time.monotonic()-started, 3)}), flush=True)
        if not 200 <= response.status < 300:
            return 1
        with tempfile.TemporaryDirectory(prefix='campus-curl-probe-') as temporary:
            filename = pathlib.Path(temporary, 'harmless-probe.zip')
            with zipfile.ZipFile(filename, 'w') as archive:
                archive.writestr('connectivity-test-only.bin', os.urandom(1024 * 1024))
            metrics = curl_upload_once(filename, info, timeout=60)
            print(json.dumps({'curlProbe': metrics}), flush=True)
            return 0 if metrics['returnCode'] == 0 and 200 <= metrics['httpStatus'] < 300 else 1
    except Exception as error:
        print(json.dumps({'errorClass': type(error).__name__, 'errno': getattr(error, 'errno', None), 'seconds': round(time.monotonic()-started, 3)}), flush=True)
        return 1
    finally:
        connection.close()


if __name__ == '__main__':
    sys.exit(main())
