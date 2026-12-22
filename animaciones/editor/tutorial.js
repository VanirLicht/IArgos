// Tutorial obligatorio del editor de animaciones MechDog (IArgos).
//
// Para usar el editor libremente hay que crear una animación básica: el perro saluda levantando la pata
// delantera izquierda. Cada paso se valida solo, mirando el estado real del editor (window.editorMechDog).
// "Omitir tutorial" lo desbloquea sin hacerlo. Queda guardado en el navegador (localStorage).

const LISTO = 'mechdog_tutorial_ok';
const $ = id => document.getElementById(id);
const E = () => window.editorMechDog;

const pasos = [
  { titulo: '¡Bienvenido al editor de IArgos!',
    texto: 'Antes de usarlo libremente vas a crear tu primera animación: <b>el perro saludando con la pata</b>. Son 3 minutos. ' +
           'Si ya sabes usarlo, toca <b>Omitir tutorial</b>.',
    boton: 'Empezar' },
  { foco: 'vista', titulo: 'La vista 3D',
    texto: 'Aquí ves al perro. <b>Arrastra</b> para girar la cámara, usa la <b>rueda</b> para acercar y los botones de arriba a la derecha para vistas rápidas. ' +
           'La caja de arriba a la izquierda te avisa si una pose choca o se cae.',
    boton: 'Entendido' },
  { foco: 'btnNueva', titulo: '1 · Animación nueva', texto: 'Toca <b>Nueva</b> para empezar una animación vacía.',
    hecho: () => pasos._nueva },
  { foco: 'txtNombre', titulo: '2 · Ponle nombre', texto: 'Escribe un nombre, por ejemplo <b>saludo</b>.',
    hecho: () => $('txtNombre').value.trim().length >= 2 },
  { foco: 'btnAgregar', ancho: 'seccionFotos', titulo: '3 · Primer fotograma: de pie',
    texto: 'Cada animación es una lista de <b>fotogramas</b> (poses). El perro va de uno a otro en el tiempo que indiques. ' +
           'Toca <b>+ Agregar fotograma</b>: se guarda la pose de pie.',
    hecho: () => E().anim.fotos.length >= 1 },
  { foco: 'btnAgregar', ancho: 'seccionFotos', titulo: '4 · Segundo fotograma',
    texto: 'Toca otra vez <b>+ Agregar fotograma</b>. Este lo vas a cambiar para que levante la pata.',
    hecho: () => E().anim.fotos.length >= 2 && E().sel === 1 },
  { foco: 'servos', titulo: '5 · Levanta la pata',
    texto: 'Con el fotograma 2 seleccionado, mueve el deslizador <b>S1</b> (hombro de la pata delantera izquierda) ' +
           'hasta que la pata quede adelante y arriba, como saludando. Prueba también <b>S2</b> (rodilla). ' +
           '<br><small>Doble clic en un deslizador lo regresa a la pose de pie.</small>',
    hecho: () => { const f = E().anim.fotos; return f.length >= 2 && Math.abs(f[1].s[0] - f[0].s[0]) >= 150; } },
  { foco: 'lstFotos', titulo: '6 · El tiempo',
    texto: 'El número junto a cada fotograma es cuánto tarda en llegar a esa pose, en milisegundos. ' +
           'Pon <b>600</b> en el fotograma 2 para que el saludo no sea brusco (si sale <b>⚠ brusco</b>, súbelo).',
    hecho: () => { const f = E().anim.fotos; return f.length >= 2 && f[1].t >= 400; } },
  { foco: 'seccionFotos', titulo: '7 · De regreso a la pose de pie',
    texto: 'Con el fotograma 2 seleccionado toca <b>+ Agregar fotograma</b> (se copia como fotograma 3) y luego <b>Pose de pie</b> ' +
           'para que baje la pata.',
    hecho: () => { const a = E().anim, P0 = E().P0; return a.fotos.length >= 3 &&
      a.fotos[a.fotos.length - 1].s.every((v, i) => Math.abs(v - P0[i]) < 30); } },
  { foco: 'btnPlay3d', titulo: '8 · Míralo en 3D', texto: 'Toca <b>▶</b> (o la barra espaciadora) para ver tu saludo en la vista 3D.',
    hecho: () => pasos._play },
  { foco: 'btnGuardar', titulo: '9 · Guárdala', texto: 'Toca <b>Guardar</b>. Tus animaciones se guardan en este navegador y puedes <b>Exportarlas</b> en el formato del firmware.',
    hecho: () => { const n = $('txtNombre').value.trim(); return !!(n && E().propias[n]); } },
  { titulo: '¡Editor desbloqueado! 🎉',
    texto: 'Ya creaste tu primera animación. Lo demás:<br>• <b>Conectar por USB</b> y <b>▶ Reproducir en el perro</b> para verla en el robot real.<br>' +
           '• <b>En vivo</b>: el perro copia cada deslizador.<br>• <b>Espejo</b>: mueve los dos lados a la vez.<br>' +
           '• Las animaciones <b>de fábrica</b> se abren como copia para que aprendas de ellas.<br>Puedes repetir este tutorial con el botón 🎓 de arriba.',
    boton: '¡A animar!', fin: true },
];

let i = -1, capa, burbuja, bloques, marco, temporizador;

function crearCapa() {
  capa = document.createElement('div'); capa.id = 'tutorial';
  bloques = ['arriba', 'abajo', 'izq', 'der'].map(() => { const d = document.createElement('div'); d.className = 'tut-bloque'; capa.append(d); return d; });
  marco = document.createElement('div'); marco.className = 'tut-marco'; capa.append(marco);
  burbuja = document.createElement('div'); burbuja.className = 'tut-burbuja';
  burbuja.innerHTML = `<div class="tut-cab"><img src="img/emblema.png" alt=""><h3></h3><span class="tut-num"></span></div>
    <div class="tut-texto"></div><div class="tut-estado"></div>
    <div class="tut-botones"><button class="tut-omitir">Omitir tutorial</button><button class="tut-sig primario"></button></div>`;
  capa.append(burbuja);
  document.body.append(capa);
  burbuja.querySelector('.tut-omitir').onclick = () => {
    if (confirm('¿Omitir el tutorial? El editor quedará desbloqueado.')) terminar();
  };
  burbuja.querySelector('.tut-sig').onclick = () => { const p = pasos[i]; if (p.fin) terminar(); else if (!p.hecho || p.hecho()) ir(i + 1); };
  $('btnNueva').addEventListener('click', () => { pasos._nueva = true; });
  $('btnPlay3d').addEventListener('click', () => { pasos._play = true; });
  document.addEventListener('keydown', e => { if (e.code === 'Space') pasos._play = true; });
}

function ir(n) {
  i = n; const p = pasos[i];
  burbuja.querySelector('h3').textContent = p.titulo;
  burbuja.querySelector('.tut-num').textContent = `${i + 1}/${pasos.length}`;
  burbuja.querySelector('.tut-texto').innerHTML = p.texto;
  const sig = burbuja.querySelector('.tut-sig');
  sig.textContent = p.boton || 'Siguiente ▶';
  sig.disabled = !!p.hecho;
  burbuja.querySelector('.tut-estado').textContent = p.hecho ? '👉 Hazlo en el editor; el tutorial avanza solo.' : '';
  burbuja.querySelector('.tut-estado').className = 'tut-estado';
  const el = p.foco && $(p.foco);
  if (el) el.scrollIntoView({ block: 'center', behavior: 'smooth' });
}

function terminar() {
  localStorage.setItem(LISTO, '1');
  clearInterval(temporizador); cancelAnimationFrame(marco._raf);
  capa?.remove(); capa = null;
}

function colocar() {
  if (!capa) return;
  const p = pasos[i];
  const el = p && p.foco && $(p.ancho || p.foco);
  const W = innerWidth, H = innerHeight;
  let r = el ? el.getBoundingClientRect() : null;
  if (r) { const m = 6; r = { left: r.left - m, top: r.top - m, right: r.right + m, bottom: r.bottom + m }; }
  const [a, b, c, d] = bloques;
  if (!r) {
    Object.assign(a.style, { left: 0, top: 0, width: W + 'px', height: H + 'px' });
    [b, c, d].forEach(x => (x.style.width = '0'));
    marco.style.display = 'none';
    Object.assign(burbuja.style, { left: (W - burbuja.offsetWidth) / 2 + 'px', top: (H - burbuja.offsetHeight) / 2 + 'px' });
  } else {
    Object.assign(a.style, { left: 0, top: 0, width: W + 'px', height: Math.max(r.top, 0) + 'px' });
    Object.assign(b.style, { left: 0, top: r.bottom + 'px', width: W + 'px', height: Math.max(H - r.bottom, 0) + 'px' });
    Object.assign(c.style, { left: 0, top: r.top + 'px', width: Math.max(r.left, 0) + 'px', height: (r.bottom - r.top) + 'px' });
    Object.assign(d.style, { left: r.right + 'px', top: r.top + 'px', width: Math.max(W - r.right, 0) + 'px', height: (r.bottom - r.top) + 'px' });
    Object.assign(marco.style, { display: 'block', left: r.left + 'px', top: r.top + 'px', width: (r.right - r.left) + 'px', height: (r.bottom - r.top) + 'px' });
    // burbuja: a la izquierda del objetivo si cabe (el panel está a la derecha), si no debajo o arriba
    const bw = burbuja.offsetWidth, bh = burbuja.offsetHeight;
    let x, y;
    if (r.left - bw - 20 > 10) { x = r.left - bw - 20; y = Math.min(Math.max(r.top, 10), H - bh - 10); }
    else if (H - r.bottom > bh + 20) { x = Math.min(Math.max(r.left, 10), W - bw - 10); y = r.bottom + 14; }
    else { x = Math.min(Math.max(r.left, 10), W - bw - 10); y = Math.max(r.top - bh - 14, 10); }
    Object.assign(burbuja.style, { left: x + 'px', top: y + 'px' });
  }
  marco._raf = requestAnimationFrame(colocar);
}

function revisar() {
  const p = pasos[i];
  if (!p || !p.hecho) return;
  if (p.hecho()) {
    const est = burbuja.querySelector('.tut-estado');
    est.textContent = '✔ ¡Muy bien!'; est.className = 'tut-estado bien';
    burbuja.querySelector('.tut-sig').disabled = false;
    if (!p._avanzando) { p._avanzando = true; setTimeout(() => { p._avanzando = false; if (pasos[i] === p) ir(i + 1); }, 900); }
  }
}

export function iniciarTutorial() {
  if (capa) return;
  pasos._nueva = false; pasos._play = false;
  crearCapa(); ir(0); colocar();
  temporizador = setInterval(revisar, 250);
}

// Botón 🎓 del encabezado
$('btnTutorial')?.addEventListener('click', iniciarTutorial);
// Primera vez: obligatorio
const esperar = () => (window.editorMechDog ? (localStorage.getItem(LISTO) ? null : iniciarTutorial()) : setTimeout(esperar, 100));
esperar();
