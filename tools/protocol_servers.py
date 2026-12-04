"""Loopback-only real SFTP and WebDAV servers for plugin integration tests."""
import asyncio
import json
import pathlib
import sys
import threading
import time
import datetime
import ipaddress
from cryptography import x509
from cryptography.x509.oid import NameOID
from cryptography.hazmat.primitives import hashes, serialization
from cryptography.hazmat.primitives.asymmetric import rsa
from cheroot.ssl.builtin import BuiltinSSLAdapter
from pyftpdlib.authorizers import DummyAuthorizer
from pyftpdlib.handlers import TLS_FTPHandler
from pyftpdlib.servers import FTPServer
from OpenSSL import SSL
import asyncssh
from cheroot.wsgi import Server
from wsgidav.wsgidav_app import WsgiDAVApp

root = pathlib.Path(sys.argv[1]).resolve()
root.mkdir(parents=True, exist_ok=True)
(root / 'remote').mkdir(exist_ok=True)
key = asyncssh.generate_private_key('ssh-ed25519')
tls_key = rsa.generate_private_key(public_exponent=65537, key_size=2048)
subject = x509.Name([x509.NameAttribute(NameOID.COMMON_NAME, 'localhost')])
now = datetime.datetime.now(datetime.timezone.utc)
cert = (x509.CertificateBuilder().subject_name(subject).issuer_name(subject)
        .public_key(tls_key.public_key()).serial_number(x509.random_serial_number())
        .not_valid_before(now - datetime.timedelta(minutes=1))
        .not_valid_after(now + datetime.timedelta(days=1))
        .add_extension(x509.SubjectAlternativeName([x509.DNSName('localhost')]), critical=False)
        .sign(tls_key, hashes.SHA256()))
(root / 'cert.pem').write_bytes(cert.public_bytes(serialization.Encoding.PEM))
(root / 'key.pem').write_bytes(tls_key.private_bytes(serialization.Encoding.PEM,
    serialization.PrivateFormat.PKCS8, serialization.NoEncryption()))

class SSHServer(asyncssh.SSHServer):
    def begin_auth(self, username):
        return True
    def password_auth_supported(self):
        return True
    def validate_password(self, username, password):
        return username == 'tester' and password == 'local-test-only'

class Faults:
    def __init__(self, app):
        self.app = app
    def __call__(self, env, start_response):
        path, method = env['PATH_INFO'], env['REQUEST_METHOD']
        if path.endswith('/fault500.txt') and method == 'PUT':
            start_response('500 Internal Server Error', [('Content-Length', '0')])
            return [b'']
        if path.endswith('/slow-root') and method == 'PROPFIND':
            time.sleep(32)
        if path.endswith('/truncated.txt') and method == 'GET':
            start_response('200 OK', [('Content-Length', '100'), ('Connection', 'close')])
            return [b'cut short']
        def response(status, headers, exc_info=None):
            if path.endswith('/badsize.txt') and method == 'HEAD':
                headers = [(k, '99999' if k.lower() == 'content-length' else v) for k, v in headers]
            return start_response(status, headers, exc_info)
        return self.app(env, response)

async def main():
    ssh = await asyncssh.create_server(
        SSHServer, '127.0.0.1', 0, server_host_keys=[key],
        sftp_factory=lambda chan: asyncssh.SFTPServer(chan, chroot=str(root)))
    app = WsgiDAVApp({
        'provider_mapping': {'/': str(root)}, 'verbose': 0,
        'simple_dc': {'user_mapping': {'*': {'tester': {'password': 'local-test-only', 'roles': []}}}},
        'http_authenticator': {'accept_basic': True, 'accept_digest': False, 'default_to_digest': False},
    })
    app = Faults(app)
    dav = Server(('127.0.0.1', 0), app)
    dav.prepare()
    threading.Thread(target=dav.serve, daemon=True).start()
    secure_dav = Server(('127.0.0.1', 0), app)
    secure_dav.ssl_adapter = BuiltinSSLAdapter(str(root / 'cert.pem'), str(root / 'key.pem'))
    secure_dav.prepare()
    threading.Thread(target=secure_dav.serve, daemon=True).start()
    authorizer = DummyAuthorizer()
    authorizer.add_user('tester', 'local-test-only', str(root), perm='elradfmwMT')
    class FTPSHandler(TLS_FTPHandler):
        certfile = str(root / 'cert.pem')
        keyfile = str(root / 'key.pem')
        tls_control_required = True
        tls_data_required = True
    FTPSHandler.authorizer = authorizer
    if '--tls12' in sys.argv:
        context = FTPSHandler.get_ssl_context()
        context.set_max_proto_version(SSL.TLS1_2_VERSION)
        FTPSHandler.ssl_context = context
    ftps = FTPServer(('127.0.0.1', 0), FTPSHandler)
    threading.Thread(target=ftps.serve_forever, daemon=True).start()
    port = ssh.get_port()
    home = root / 'home' / '.ssh'
    home.mkdir(parents=True, exist_ok=True)
    (home / 'known_hosts').write_text(
        f'[127.0.0.1]:{port} ' + key.export_public_key().decode(), encoding='utf-8')
    (root / 'wrong_hosts').write_text(f'[127.0.0.1]:{port} ' +
        asyncssh.generate_private_key('ssh-ed25519').export_public_key().decode(), encoding='utf-8')
    (root / 'ready.json').write_text(json.dumps({'sftp': port, 'webdav': dav.bind_addr[1],
        'https': secure_dav.bind_addr[1], 'ftps': ftps.socket.getsockname()[1]}))
    await asyncio.Event().wait()

asyncio.run(main())
