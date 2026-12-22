"""Utilidad para el REPL MicroPython del MechDog (raw REPL, sin reiniciar el ESP32).

Uso:
  python mechdog_repl.py COM8 respaldar <carpeta>     copia todos los archivos del perro a la PC
  python mechdog_repl.py COM8 exec "<código>"          ejecuta código y muestra la salida
  python mechdog_repl.py COM8 subir <local> <remoto>   sube un archivo al perro
"""
import os, sys, time, serial


class Repl:
    def __init__(self, puerto):
        s = serial.Serial()
        s.port, s.baudrate, s.timeout = puerto, 115200, 0.1
        s.dtr = False
        s.rts = False
        s.open()
        self.s = s
        s.write(b"\r\x03\x03")
        time.sleep(0.5)
        s.reset_input_buffer()
        s.write(b"\x01")  # raw REPL
        self._esperar(b"raw REPL; CTRL-B to exit\r\n>", 3)

    def _esperar(self, fin, seg):
        buf, t = b"", time.time() + seg
        while not buf.endswith(fin):
            if time.time() > t:
                raise TimeoutError(f"no llegó {fin!r}; recibido {buf[-200:]!r}")
            buf += self.s.read(1)
        return buf

    def exec(self, codigo, seg=20):
        self.s.write(codigo.encode() + b"\x04")
        self._esperar(b"OK", 3)
        sal = self._esperar(b"\x04", seg)[:-1]
        err = self._esperar(b"\x04", seg)[:-1]
        self._esperar(b">", 3)
        if err:
            raise RuntimeError(err.decode("utf-8", "replace"))
        return sal

    def cerrar(self):
        self.s.write(b"\x02")  # vuelve al REPL normal
        self.s.close()


def main():
    puerto, accion = sys.argv[1], sys.argv[2]
    r = Repl(puerto)
    try:
        if accion == "exec":
            print(r.exec(sys.argv[3]).decode("utf-8", "replace"))
        elif accion == "respaldar":
            dest = sys.argv[3]
            os.makedirs(dest, exist_ok=True)
            nombres = eval(r.exec("import os;print(os.listdir('/'))"))
            for n in nombres:
                datos = r.exec(
                    "import ubinascii\n"
                    f"f=open('/{n}','rb')\n"
                    "while True:\n"
                    " b=f.read(512)\n"
                    " if not b: break\n"
                    " print(ubinascii.b2a_base64(b).decode().strip())\n"
                    "f.close()", 60)
                import binascii
                crudo = b"".join(binascii.a2b_base64(l) for l in datos.split())
                with open(os.path.join(dest, n), "wb") as f:
                    f.write(crudo)
                print(f"{n}: {len(crudo)} bytes")
        elif accion == "subir":
            local, remoto = sys.argv[3], sys.argv[4]
            # a un temporal, se verifica el tamaño y solo entonces se renombra: nunca queda un archivo a medias
            datos = open(local, "rb").read()
            tmp = remoto + ".tmp"
            r.exec(f"f=open('{tmp}','wb')")
            for i in range(0, len(datos), 128):
                for intento in range(3):
                    try:
                        r.exec(f"f.write({datos[i:i+128]!r})", 10)
                        break
                    except TimeoutError:
                        if intento == 2:
                            raise
                        time.sleep(0.5); r.s.reset_input_buffer(); r.s.write(b"\x03\x03\x01"); time.sleep(0.3)
                        r.s.reset_input_buffer()
                        r.exec(f"f.close();f=open('{tmp}','ab');f.seek(0,2)")
                        tam = int(r.exec(f"import os;print(os.stat('{tmp}')[6])"))
                        if tam != i:
                            raise RuntimeError(f"temporal de {tam} bytes, se esperaban {i}")
            r.exec("f.close()")
            tam = int(r.exec(f"import os;print(os.stat('{tmp}')[6])"))
            if tam != len(datos):
                raise RuntimeError(f"subida incompleta: {tam} de {len(datos)} bytes; {remoto} no se tocó")
            r.exec(f"import os\ntry:\n os.remove('{remoto}')\nexcept OSError:\n pass\nos.rename('{tmp}','{remoto}')")
            print(f"subido {remoto}: {len(datos)} bytes (verificado)")
    finally:
        r.cerrar()


if __name__ == "__main__":
    main()
