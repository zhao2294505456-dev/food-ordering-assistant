import contextlib
import io
import pathlib
import tempfile
import unittest
from unittest.mock import patch

import upload_cloudbase as uploader


class UploadBoundaryTest(unittest.TestCase):
    def fixture(self, root, names=None):
        for name in names or uploader.ALLOWED:
            item = root / name
            if name in ('user', 'console', 'backend'):
                item.mkdir()
            else:
                item.write_bytes(b'compiled-test-artifact')

    def test_refuses_untrusted_or_unencrypted_upload_destination(self):
        for url in ['http://cloudbaserun-code-cos.cloudbase.net/file', 'https://attacker.example/file',
                    'https://cloudbase.net.attacker.example/file', 'https://user@upload.cloudbase.net/file']:
            with self.subTest(url=url), self.assertRaises(ValueError):
                uploader.upload_target(url)

    def test_refuses_private_configuration_inside_compiled_directory(self):
        with tempfile.TemporaryDirectory() as temporary:
            root = pathlib.Path(temporary, 'compiled')
            root.mkdir()
            self.fixture(root)
            (root / 'user' / '.env.local').write_text('private-test-value')
            with self.assertRaises(ValueError):
                uploader.archive(root, pathlib.Path(temporary, 'package.zip'))

    def test_source_upload_rejects_accidentally_included_full_binary(self):
        with tempfile.TemporaryDirectory() as temporary:
            root = pathlib.Path(temporary, 'source')
            root.mkdir()
            self.fixture(root, uploader.SOURCE_ALLOWED)
            (root / 'app.jar').write_bytes(b'unexpected-full-binary')
            with self.assertRaises(ValueError):
                uploader.archive(root, pathlib.Path(temporary, 'package.zip'))

    def test_refuses_symlink_outside_compiled_directory(self):
        with tempfile.TemporaryDirectory() as temporary:
            root = pathlib.Path(temporary, 'compiled')
            root.mkdir()
            self.fixture(root)
            outside = pathlib.Path(temporary, 'private.txt')
            outside.write_text('private-test-value')
            try:
                (root / 'user' / 'escape.txt').symlink_to(outside)
            except OSError:
                self.skipTest('Creating symlinks is unavailable for this Windows account')
            with self.assertRaises(ValueError):
                uploader.archive(root, pathlib.Path(temporary, 'package.zip'))

    def test_does_not_follow_redirect_or_print_private_response(self):
        for status in (302, 403):
            with self.subTest(status=status), tempfile.TemporaryDirectory() as temporary:
                filename = pathlib.Path(temporary, 'package.zip')
                filename.write_bytes(b'compiled-test-artifact')
                output = io.StringIO()
                with patch('http.client.HTTPSConnection') as connection, contextlib.redirect_stdout(output):
                    response = connection.return_value.getresponse.return_value
                    response.status = status
                    response.read.return_value = b'private-signed-response'
                    with self.assertRaises(ValueError):
                        uploader.upload(filename, {'UploadUrl': 'https://upload.cloudbase.net/file?signature=private-test-signature'})
                self.assertEqual(connection.call_count, 1)
                self.assertNotIn('private', output.getvalue())
                self.assertIn(str(status), output.getvalue())


if __name__ == '__main__':
    unittest.main()
