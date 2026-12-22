"""Servidor local del editor de animaciones MechDog.

Sirve la página (como python -m http.server) y hace de puente con el puerto serie del perro.
El navegador, al abrir el puerto, activa la línea RTS y eso reinicia el ESP32 (los servos patalean).
Aquí el puerto se abre con DTR y RTS apagados desde el principio, así que el perro no se reinicia.

Uso: python servidor.py   (lo arranca Abrir_editor_animaciones.bat)
"""
import os, threading, time
from http.server import ThreadingHTTPServer, SimpleHTTPRequestHandler

try:                       # sin pyserial la página funciona igual y el USB va por Web Serial del navegador
    import serial
    import serial.tools.list_ports
except ImportError:
    serial = None

PUERTO_WEB = int(os.environ.get("PUERTO_EDITOR", 8765))
CARPETA = os.path.dirname(os.path.abspath(__file__))


class Serie:
    def __init__(self):
        self.s = None
        self.buf = bytearray()
        self.cond = threading.Condition()

    def abrir(self):
        if serial is None:
            raise NotImplementedError("sin pyserial: el navegador se conecta con Web Serial (pip install pyserial evita que el perro se reinicie)")
        if self.s:
            return self.s.port
        candidatos = [p.device for p in serial.tools.list_ports.comports() if p.vid == 0x1A86]   # adaptador CH340
        if not candidatos:
            raise RuntimeError("no encontré el perro por USB (adaptador CH340)")
        s = serial.Serial()
        s.port, s.baudrate, s.timeout = candidatos[0], 115200, 0.05
        s.dtr = False          # se fijan ANTES de abrir: el puerto nunca activa RTS, el ESP32 no se reinicia
        s.rts = False
        s.open()
        self.s, self.buf = s, bytearray()
        threading.Thread(target=self._leer, daemon=True).start()
        return s.port

    def _leer(self):
        s = self.s
        while self.s is s:
            try:
                d = s.read(512)
            except Exception:
                break
            if d:
                with self.cond:
                    self.buf += d
                    self.cond.notify_all()

    def leer(self, espera=0.25):
        with self.cond:
            if not self.buf:
                self.cond.wait(espera)
            d, self.buf = bytes(self.buf), bytearray()
            return d

    def escribir(self, d):
        if not self.s:
            raise RuntimeError("puerto cerrado")
        self.s.write(d)

    def cerrar(self):
        s, self.s = self.s, None
        if s:
            s.close()


serie = Serie()


class Manejador(SimpleHTTPRequestHandler):
    def __init__(self, *a, **k):
        super().__init__(*a, directory=CARPETA, **k)

    def log_message(self, *a):
        pass

    def _responder(self, codigo, datos=b"", tipo="application/octet-stream"):
        self.send_response(codigo)
        self.send_header("Content-Type", tipo)
        self.send_header("Content-Length", str(len(datos)))
        self.send_header("Cache-Control", "no-store")
        self.end_headers()
        self.wfile.write(datos)

    def do_GET(self):
        if self.path == "/serie/leer":
            try:
                return self._responder(200, serie.leer())
            except Exception as e:
                return self._responder(500, str(e).encode(), "text/plain; charset=utf-8")
        return super().do_GET()

    def do_POST(self):
        n = int(self.headers.get("Content-Length") or 0)
        cuerpo = self.rfile.read(n) if n else b""
        try:
            if self.path == "/serie/abrir":
                return self._responder(200, serie.abrir().encode(), "text/plain; charset=utf-8")
            if self.path == "/serie/escribir":
                serie.escribir(cuerpo)
                return self._responder(200)
            if self.path == "/serie/cerrar":
                serie.cerrar()
                return self._responder(200)
        except NotImplementedError as e:
            return self._responder(501, str(e).encode(), "text/plain; charset=utf-8")
        except Exception as e:
            return self._responder(500, str(e).encode(), "text/plain; charset=utf-8")
        self._responder(404)


if __name__ == "__main__":
    if serial is None:
        print("Aviso: falta pyserial (pip install pyserial). El editor funciona; el USB irá por el navegador y el perro se reinicia al conectar.")
    print(f"Editor MechDog en http://127.0.0.1:{PUERTO_WEB}/editor/  (Ctrl+C para cerrar)")
    ThreadingHTTPServer(("127.0.0.1", PUERTO_WEB), Manejador).serve_forever()
