"""
Cerebro grande de IArgos en la PC.

- Responde al "¿hay alguien?" del teléfono (UDP 5055, difusión en la red) con el puerto del cerebro.
- Recibe las pláticas en HTTP 5056 (/chat) y las pasa a Ollama (gemma3:4b en la RTX 3050), en streaming.
- /salud dice si está vivo.

Uso: doble clic en MechDog_CEREBRO_PC.bat (deja la ventana abierta mientras platicas).
"""
import json
import socket
import subprocess
import threading
import time
import urllib.request
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

OLLAMA = "http://127.0.0.1:11434"
OLLAMA_EXE = r"M:\Ollama\ollama.exe"
MODELO = "gemma3:4b"
PUERTO_UDP = 5055
PUERTO_HTTP = 5056
OPCIONES = {"num_ctx": 1536, "num_predict": 110, "temperature": 0.8}


def ollama_vivo():
    try:
        urllib.request.urlopen(OLLAMA + "/api/version", timeout=2).read()
        return True
    except Exception:
        return False


def asegurar_ollama():
    if ollama_vivo():
        return
    print("Arrancando Ollama...")
    subprocess.Popen([OLLAMA_EXE, "serve"], creationflags=0x08000000)  # sin ventana
    for _ in range(30):
        time.sleep(1)
        if ollama_vivo():
            return
    raise SystemExit("No pude arrancar Ollama.")


def precalentar():
    """Carga el modelo en la tarjeta de video y lo deja cargado (keep_alive -1)."""
    t0 = time.time()
    cuerpo = json.dumps({"model": MODELO, "keep_alive": -1, "stream": False, "options": OPCIONES,
                         "messages": [{"role": "user", "content": "hola"}]}).encode()
    urllib.request.urlopen(urllib.request.Request(OLLAMA + "/api/chat", cuerpo,
                                                  {"Content-Type": "application/json"}), timeout=180).read()
    print(f"Modelo {MODELO} listo en {time.time() - t0:.1f} s")


def difusion():
    s = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
    s.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
    s.bind(("0.0.0.0", PUERTO_UDP))
    while True:
        datos, quien = s.recvfrom(256)
        if datos.strip() == b"IARGOS?":
            s.sendto(f"IARGOS-PC {PUERTO_HTTP}".encode(), quien)
            print(f"El perro me encontró desde {quien[0]}")


class Manejador(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.0"

    def log_message(self, *a):
        pass

    def do_GET(self):
        if self.path.startswith("/salud"):
            r = json.dumps({"ok": True, "modelo": MODELO}).encode()
            self.send_response(200)
            self.send_header("Content-Type", "application/json")
            self.send_header("Content-Length", str(len(r)))
            self.end_headers()
            self.wfile.write(r)
        else:
            self.send_error(404)

    def do_POST(self):
        if not self.path.startswith("/chat"):
            self.send_error(404)
            return
        n = int(self.headers.get("Content-Length", "0"))
        try:
            pedido = json.loads((self.rfile.read(n) or b"{}").decode("utf-8", "replace"))
        except ValueError:
            self.send_error(400, "JSON mal formado")
            return
        mensajes = pedido.get("messages", [])
        if mensajes:
            print("Le dicen:", mensajes[-1].get("content", ""))
        cuerpo = json.dumps({"model": MODELO, "keep_alive": -1, "stream": True, "options": OPCIONES,
                             "messages": mensajes}).encode()
        t0 = time.time()
        try:
            arriba = urllib.request.urlopen(urllib.request.Request(OLLAMA + "/api/chat", cuerpo,
                                                                  {"Content-Type": "application/json"}), timeout=60)
        except Exception as e:
            self.send_error(502, str(e))
            return
        self.send_response(200)
        self.send_header("Content-Type", "application/x-ndjson")
        self.end_headers()
        texto = []
        for linea in arriba:
            self.wfile.write(linea)
            self.wfile.flush()
            try:
                texto.append(json.loads(linea).get("message", {}).get("content", ""))
            except Exception:
                pass
        print(f"Contesta ({time.time() - t0:.1f} s):", "".join(texto).strip())


def main():
    asegurar_ollama()
    precalentar()
    threading.Thread(target=difusion, daemon=True).start()
    ip = socket.gethostbyname(socket.gethostname())
    print(f"Cerebro de IArgos listo en http://{ip}:{PUERTO_HTTP}  (deja esta ventana abierta)")
    print("Si Windows pregunta por el firewall, dale Permitir (redes privadas).")
    ThreadingHTTPServer(("0.0.0.0", PUERTO_HTTP), Manejador).serve_forever()


if __name__ == "__main__":
    main()
