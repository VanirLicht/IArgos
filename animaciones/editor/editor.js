// Editor de animaciones MechDog: modelo 3D, choques, fotogramas y reproducción en el perro por USB.
import * as THREE from 'three';
import { OrbitControls } from 'three/addons/OrbitControls.js';
import { RoundedBoxGeometry } from 'three/addons/RoundedBoxGeometry.js';

// ═════════════════════════ Calibración ═════════════════════════
// Ejes del robot: x hacia la cabeza, y hacia la izquierda, z hacia arriba (mm).
const CAL = {
  G: 0.08,                  // grados por µs (calibrado con el sensor del perro: ~160° en todo el rango)
  L1: 62,                   // muslo: eje del hombro → eje de la rodilla
  L2: 66,                   // espinilla + punta del pie (55 + 13 en ángulo)
  PUNTA: 13,
  BRAZO: 16,                // brazo del servo de rodilla (paralelogramo con la varilla)
  HX: 63, HY: 46,           // hombros: ±63 mm (126 entre ejes) y ±46 mm (93 de lado a lado)
  P0: [2127, 1619, 2196, 1602, 873, 1381, 804, 1398],   // pose de pie de fábrica
  // Cómo cambia el ángulo en la vista lateral al subir el pulso (medido en el perro; la derecha va en espejo).
  DIR: [-1, 1, -1, 1, 1, -1, 1, -1],
  PIE0: { del: [-3.75, -80], tra: [-8.25, -80] },        // pie respecto al hombro en la pose de pie (firmware)
  VEL_MAX: 6,               // µs por ms: más rápido se marca como brusco
  // Protección de los servos (la aplica el propio perro a cada orden):
  VEL_SEGURA: 2,            // µs por ms en movimientos sueltos (en vivo, cambio de fotograma o de animación)
  VEL_TOPE: 8,              // µs por ms máximos dentro de una animación (las de fábrica llegan a ~5.5)
  // Calibrado contra el sensor del perro en las 15 animaciones de fábrica (modo #calibrar):
  // error medio 3.3° de cabeceo y 2.4° de alabeo.
  MARGEN_CAIDA: 0,          // mm que el centro de masa puede salir del apoyo sin que el perro se ladee
  CM: [0, 0, 20],           // centro de masa en ejes del cuerpo (mm)
  CONO: 25,                 // grados: apoyos "cercanos" al anterior, a los que puede acomodarse sin saltar
  SUBIDA: 0.02,             // mm por paso: si el centro de masa sube más que esto, busca un apoyo más bajo
  HOLGURA: 8,              // mm: más cerca que esto, la pata delantera y la trasera del mismo lado se marcan como muy juntas
  // Ángulo muslo-espinilla. La fábrica usa de 38° a 138°: fuera de eso se avisa; fuera de los extremos, choque.
  RODILLA: { avisoMin: 33, avisoMax: 143, maloMin: 18, maloMax: 165 },
};
const PATAS = [
  { nombre: 'Delantera izquierda', sx: 1,  sy: 1,  h: 0, k: 1, tipo: 'del', art: ['Hombro', 'Rodilla'] },
  { nombre: 'Trasera izquierda',   sx: -1, sy: 1,  h: 2, k: 3, tipo: 'tra', art: ['Cadera', 'Rodilla'] },
  { nombre: 'Delantera derecha',   sx: 1,  sy: -1, h: 4, k: 5, tipo: 'del', art: ['Hombro', 'Rodilla'] },
  { nombre: 'Trasera derecha',     sx: -1, sy: -1, h: 6, k: 7, tipo: 'tra', art: ['Cadera', 'Rodilla'] },
];
const ESPEJO = { 0: 4, 1: 5, 2: 6, 3: 7 };
const NOMBRES_FABRICA = {
  stand_four_legs: 'De pie', sit_dowm: 'Sentarse', go_prone: 'Echarse', handshake: 'Dar la pata',
  nodding_motion: 'Asentir con la cabeza', boxing: 'Boxeo', left_foot_kick: 'Patada izquierda',
  right_foot_kick: 'Patada derecha', right_foot_kick_2: 'Patada derecha (variante)', stand_two_legs: 'Pararse en dos patas',
  two_legs_back: 'Dos patas hacia atrás', pee: 'Hacer pipí', press_up: 'Lagartijas', stretch_oneself: 'Estirarse',
  scrape_a_bow: 'Reverencia',
};

const RAD = Math.PI / 180;
function ik(dx, dz) {            // ángulos (rad) de muslo y espinilla con la rodilla hacia atrás
  const d = Math.hypot(dx, dz);
  const a = Math.acos((CAL.L1 ** 2 + d * d - CAL.L2 ** 2) / (2 * CAL.L1 * d));
  const muslo = Math.atan2(dz, dx) - a;
  return [muslo, Math.atan2(dz - CAL.L1 * Math.sin(muslo), dx - CAL.L1 * Math.cos(muslo))];
}
const ANG0 = { del: ik(...CAL.PIE0.del), tra: ik(...CAL.PIE0.tra) };
const grados = (p, i) => CAL.DIR[i] * CAL.G * (p[i] - CAL.P0[i]);
const limitar = v => Math.max(500, Math.min(2500, Math.round(v)));
const idFirmware = n => n.normalize('NFD').replace(/[\u0300-\u036f]/g, '').toLowerCase()
  .replace(/[^a-z0-9]+/g, '_').replace(/^_+|_+$/g, '') || 'animacion';

// ═════════════════════════ Cinemática y choques ═════════════════════════
const V = (x, y, z) => new THREE.Vector3(x, y, z);
function cinematica(p) {
  return PATAS.map(pt => {
    const [m0, e0] = ANG0[pt.tipo];
    // La rodilla gira junto con el muslo: el servo de rodilla fija el ángulo entre muslo y espinilla.
    const m = m0 + grados(p, pt.h) * RAD, e = e0 + (grados(p, pt.h) + grados(p, pt.k)) * RAD;
    const hombro = V(pt.sx * CAL.HX, pt.sy * CAL.HY, 0);
    const dirM = V(Math.cos(m), 0, Math.sin(m)), dirE = V(Math.cos(e), 0, Math.sin(e));
    const rodilla = hombro.clone().addScaledVector(dirM, CAL.L1);
    const pie = rodilla.clone().addScaledVector(dirE, CAL.L2);
    const tobillo = rodilla.clone().addScaledVector(dirE, CAL.L2 - CAL.PUNTA);
    const brazo = hombro.clone().addScaledVector(dirE, -CAL.BRAZO);      // punta del brazo del servo de rodilla
    const talon = rodilla.clone().addScaledVector(dirE, -CAL.BRAZO);     // donde la varilla toca la espinilla
    const rel = (e - m) / RAD;                                            // ángulo entre muslo y espinilla
    return { hombro, rodilla, tobillo, pie, brazo, talon, rel };
  });
}
// Esquinas del cuerpo y del sensor, para saber si tocan el suelo
const PUNTOS_CUERPO = [];
for (const x of [-88, 88]) for (const y of [-36, 36]) for (const z of [-5, 33]) PUNTOS_CUERPO.push(V(x, y, z));
PUNTOS_CUERPO.push(V(104, 12, 8), V(104, -12, 8));

function distPuntoSeg(p, a, b) {          // en el plano x-z
  const abx = b.x - a.x, abz = b.z - a.z, L = abx * abx + abz * abz;
  const t = L ? Math.max(0, Math.min(1, ((p.x - a.x) * abx + (p.z - a.z) * abz) / L)) : 0;
  return Math.hypot(p.x - (a.x + t * abx), p.z - (a.z + t * abz));
}
function distSegs(a, b, c, d) {
  const cr = (o, p, q) => (p.x - o.x) * (q.z - o.z) - (p.z - o.z) * (q.x - o.x);
  const d1 = cr(c, d, a), d2 = cr(c, d, b), d3 = cr(a, b, c), d4 = cr(a, b, d);
  if (((d1 > 0) !== (d2 > 0)) && ((d3 > 0) !== (d4 > 0))) return 0;
  return Math.min(distPuntoSeg(a, c, d), distPuntoSeg(b, c, d), distPuntoSeg(c, a, b), distPuntoSeg(d, a, b));
}
const segsPata = q => [[q.hombro, q.rodilla], [q.talon, q.pie]];

function casco(pts) {                     // envolvente convexa en x-y
  pts = pts.slice().sort((a, b) => a.x - b.x || a.y - b.y);
  if (pts.length < 3) return pts;
  const cr = (o, a, b) => (a.x - o.x) * (b.y - o.y) - (a.y - o.y) * (b.x - o.x);
  const lo = [], hi = [];
  for (const p of pts) { while (lo.length >= 2 && cr(lo.at(-2), lo.at(-1), p) <= 0) lo.pop(); lo.push(p); }
  for (const p of pts.slice().reverse()) { while (hi.length >= 2 && cr(hi.at(-2), hi.at(-1), p) <= 0) hi.pop(); hi.push(p); }
  return lo.slice(0, -1).concat(hi.slice(0, -1));
}
function dentro(poli, q, margen = 3) {
  if (poli.length < 3) return false;
  for (let i = 0; i < poli.length; i++) {
    const a = poli[i], b = poli[(i + 1) % poli.length];
    if (((b.x - a.x) * (q.y - a.y) - (b.y - a.y) * (q.x - a.x)) / Math.hypot(b.x - a.x, b.y - a.y) < margen) return false;
  }
  return true;
}

// Caras sobre las que el perro puede descansar: planos por 3 puntos con todos los demás por encima
// (caras inferiores de su envolvente). Para cada una: su normal (hacia arriba, en ejes del cuerpo) y si el
// centro de masa, bajado a lo largo de la normal, cae dentro del triángulo.
function carasApoyo(ps, cm) {
  const minCos = Math.cos(75 * RAD);
  const caras = [];
  const ab = new THREE.Vector3(), ac = new THREE.Vector3(), n = new THREE.Vector3(), t = new THREE.Vector3();
  for (let i = 0; i < ps.length; i++) for (let j = i + 1; j < ps.length; j++) for (let k = j + 1; k < ps.length; k++) {
    const a = ps[i], b = ps[j], c = ps[k];
    n.crossVectors(ab.subVectors(b, a), ac.subVectors(c, a));
    const L = n.length(); if (L < 1) continue;
    n.divideScalar(L); if (n.z < 0) n.negate();
    if (n.z < minCos) continue;
    let ok = true;
    for (const p of ps) if (t.subVectors(p, a).dot(n) < -0.5) { ok = false; break; }
    if (!ok) continue;
    const q = cm.clone().addScaledVector(n, -t.subVectors(cm, a).dot(n));
    const s1 = n.dot(t.crossVectors(ab.subVectors(b, a), ac.subVectors(q, a)));
    const s2 = n.dot(t.crossVectors(ab.subVectors(c, b), ac.subVectors(q, b)));
    const s3 = n.dot(t.crossVectors(ab.subVectors(a, c), ac.subVectors(q, c)));
    caras.push({ n: n.clone(), conCM: s1 >= 0 && s2 >= 0 && s3 >= 0, altura: t.subVectors(cm, a).dot(n) });
  }
  return caras.length ? caras : [{ n: V(0, 0, 1), conCM: false, altura: 0 }];
}
// Distancia del punto q fuera del polígono convexo (negativa si queda dentro).
function fueraDe(poli, q) {
  if (!poli.length) return Infinity;
  if (poli.length === 1) return Math.hypot(q.x - poli[0].x, q.y - poli[0].y);
  let dentroMin = Infinity, fuera = false, distBorde = Infinity;
  for (let i = 0; i < poli.length; i++) {
    const a = poli[i], b = poli[(i + 1) % poli.length];
    const L = Math.hypot(b.x - a.x, b.y - a.y) || 1;
    const lado = ((b.x - a.x) * (q.y - a.y) - (b.y - a.y) * (q.x - a.x)) / L;
    if (lado < 0 || poli.length < 3) fuera = true;
    dentroMin = Math.min(dentroMin, lado);
    const t = Math.max(0, Math.min(1, ((q.x - a.x) * (b.x - a.x) + (q.y - a.y) * (b.y - a.y)) / (L * L)));
    distBorde = Math.min(distBorde, Math.hypot(q.x - (a.x + t * (b.x - a.x)), q.y - (a.y + t * (b.y - a.y))));
  }
  return fuera ? distBorde : -dentroMin;
}

// Analiza una pose: colocación sobre el suelo, choques, límites y equilibrio.
// nPrev: estado del instante anterior {n: normal del suelo en ejes del cuerpo, altura del centro de masa}.
// El perro conserva su forma de apoyarse mientras pueda; sin nPrev parte de la postura estable más nivelada.
function analizar(p, conSuelo, nPrev = null) {
  const pts = cinematica(p);
  const M = new THREE.Matrix4();
  const candidatos = [
    ...pts.map((q, i) => ({ v: q.pie, que: 'pie', i })),
    ...pts.map((q, i) => ({ v: q.tobillo, que: 'pie', i })),
    ...pts.map((q, i) => ({ v: q.rodilla, que: 'rodilla', i })),
    ...pts.map((q, i) => ({ v: q.talon, que: 'rodilla', i })),
    ...PUNTOS_CUERPO.map(v => ({ v, que: 'cuerpo' })),
  ];
  const CM = V(...CAL.CM);
  // Apoya el cuerpo sobre la cara de normal n y calcula qué toca el suelo y dónde queda el centro de masa.
  function apoyar(n) {
    M.makeRotationFromQuaternion(new THREE.Quaternion().setFromUnitVectors(n, V(0, 0, 1)));
    candidatos.forEach(c => (c.w = c.v.clone().applyMatrix4(M)));
    const minZ = conSuelo ? Math.min(...candidatos.map(c => c.w.z)) : -80;
    M.premultiply(new THREE.Matrix4().makeTranslation(0, 0, -minZ));
    candidatos.forEach(c => (c.w.z -= minZ));
    const tocan = candidatos.filter(c => c.w.z < 4);
    const poli = casco(tocan.map(c => c.w));
    const cm = CM.clone().applyMatrix4(M);
    return { tocan, poli, cm, fuera: fueraDe(poli, cm) };
  }
  let apoyo, ladeado = false, normal = V(0, 0, 1), alturaCM = 0;
  if (conSuelo) {
    // Sigue apoyado como en el instante anterior (sin saltos). Si un servo lo obliga a subir el centro de masa,
    // se acomoda en el apoyo cercano más bajo, como hace la gravedad. Si el apoyo actual ya no lo sostiene,
    // aguanta mientras el centro de masa no salga claramente (fricción y rigidez); si sale, rueda.
    const ref = nPrev ? nPrev.n : V(0, 0, 1);
    const masCercana = lista => lista.reduce((a, b) => (b.n.dot(ref) > a.n.dot(ref) ? b : a));
    const masBaja = lista => lista.reduce((a, b) => (b.altura < a.altura ? b : a));
    const caras = carasApoyo(candidatos.map(c => c.v), CM);
    const sostienen = caras.filter(c => c.conCM && c.n.dot(ref) >= Math.cos(CAL.CONO * RAD));
    let cara = masCercana(caras);                       // seguir apoyado como antes
    if (!nPrev) {
      if (sostienen.length) cara = masCercana(sostienen); // pose suelta: la postura estable más nivelada
    } else if (sostienen.length) {
      // Si el movimiento lo obliga a subir el centro de masa, el perro se acomoda en el apoyo cercano más bajo.
      const baja = masBaja(sostienen);
      if (cara.conCM && cara.altura > nPrev.altura + CAL.SUBIDA && baja.altura < cara.altura - 0.3) cara = baja;
    }
    apoyo = apoyar(cara.n);
    const conCM = caras.filter(c => c.conCM);
    if (!cara.conCM && apoyo.fuera > CAL.MARGEN_CAIDA && conCM.length) {
      cara = sostienen.length ? masBaja(sostienen) : masCercana(conCM); apoyo = apoyar(cara.n); ladeado = !sostienen.length;
    }
    normal = cara.n; alturaCM = cara.altura;
  } else apoyo = apoyar(normal);

  const avisos = [];                      // {nivel: 'mal'|'aviso'|'info', texto, patas:[i], cuerpo}
  // Choque entre la pata delantera y la trasera del mismo lado
  for (const [a, b, lado] of [[0, 1, 'izquierdo'], [2, 3, 'derecho']]) {
    let d = Infinity;
    for (const s of segsPata(pts[a])) for (const t of segsPata(pts[b])) d = Math.min(d, distSegs(s[0], s[1], t[0], t[1]));
    if (d < 1.5) avisos.push({ nivel: 'mal', texto: `Se cruzan las patas del lado ${lado}`, patas: [a, b] });
    else if (d < CAL.HOLGURA) avisos.push({ nivel: 'aviso', texto: `Patas del lado ${lado} muy juntas (${d.toFixed(0)} mm)`, patas: [a, b] });
  }
  // Límites de la rodilla (varilla) y de los servos
  const R = CAL.RODILLA;
  pts.forEach((q, i) => {
    const txt = q.rel < R.avisoMin ? 'muy cerrada' : 'muy abierta';
    if (q.rel < R.maloMin || q.rel > R.maloMax)
      avisos.push({ nivel: 'mal', texto: `${PATAS[i].nombre}: rodilla ${txt} (${q.rel.toFixed(0)}°), la varilla choca`, patas: [i] });
    else if (q.rel < R.avisoMin || q.rel > R.avisoMax)
      avisos.push({ nivel: 'aviso', texto: `${PATAS[i].nombre}: rodilla ${txt} (${q.rel.toFixed(0)}°), más que en las animaciones de fábrica`, patas: [i] });
  });
  const topes = p.map((v, i) => (v <= 500 || v >= 2500 ? i : -1)).filter(i => i >= 0);
  if (topes.length) avisos.push({ nivel: 'aviso', texto: `Servo en el tope: ${topes.map(i => 'S' + (i + 1)).join(', ')}`,
    patas: topes.map(i => PATAS.findIndex(pt => pt.h === i || pt.k === i)) });

  // Contacto con el suelo y equilibrio
  // equilibrio: 'estable' | 'limite' (sale un poco, el perro aguanta) | 'ladeado' (se inclina hasta apoyarse en otra cosa)
  let equilibrio = 'estable', nApoyo = 0;
  const { tocan, poli, cm } = apoyo;
  if (conSuelo) {
    nApoyo = new Set(tocan.filter(c => c.que === 'pie').map(c => c.i)).size;
    const rodillas = [...new Set(tocan.filter(c => c.que === 'rodilla').map(c => c.i))];
    if (rodillas.length) avisos.push({ nivel: 'aviso', texto: `Rodilla en el suelo: ${rodillas.map(i => PATAS[i].nombre.toLowerCase()).join(', ')}`, patas: rodillas });
    if (tocan.some(c => c.que === 'cuerpo')) avisos.push({ nivel: 'info', texto: 'El cuerpo descansa en el suelo', cuerpo: true });
    equilibrio = ladeado ? 'ladeado' : apoyo.fuera > -3 ? 'limite' : 'estable';
  }
  return { pts, M, avisos, equilibrio, estable: equilibrio !== 'ladeado', nApoyo, poli, cm, estado: { n: normal, altura: alturaCM } };
}

// ═════════════════════════ Escena ═════════════════════════
const lienzo = document.getElementById('lienzo');
const render = new THREE.WebGLRenderer({ canvas: lienzo, antialias: true });
render.setPixelRatio(devicePixelRatio);
render.shadowMap.enabled = true;
render.shadowMap.type = THREE.PCFSoftShadowMap;
render.toneMapping = THREE.ACESFilmicToneMapping;
const escena = new THREE.Scene();
escena.background = new THREE.Color(0x15171a);
escena.fog = new THREE.Fog(0x15171a, 900, 2200);
const camara = new THREE.PerspectiveCamera(38, 1, 1, 5000);
const orbita = new OrbitControls(camara, lienzo);
orbita.enableDamping = true;
orbita.maxPolarAngle = Math.PI * 0.495;

escena.add(new THREE.HemisphereLight(0xdfe8ff, 0x3a3630, 1.5));
const sol = new THREE.DirectionalLight(0xffffff, 2.4);
sol.position.set(220, 420, 180);
sol.castShadow = true;
sol.shadow.mapSize.set(2048, 2048);
sol.shadow.radius = 4;
Object.assign(sol.shadow.camera, { left: -260, right: 260, top: 260, bottom: -260, near: 50, far: 1200 });
escena.add(sol);
const relleno = new THREE.DirectionalLight(0xffe2b0, 0.6);
relleno.position.set(-300, 150, -200);
escena.add(relleno);

const suelo = new THREE.Mesh(new THREE.CircleGeometry(1400, 64), new THREE.MeshStandardMaterial({ color: 0x22252a, roughness: 0.95 }));
suelo.rotation.x = -Math.PI / 2;
suelo.receiveShadow = true;
escena.add(suelo);
const rejilla = new THREE.GridHelper(1200, 60, 0x3b4048, 0x2a2e34);
rejilla.position.y = 0.3;
escena.add(rejilla);

const mundo = new THREE.Group();          // dentro de "mundo", z es arriba (ejes del robot)
mundo.rotation.x = -Math.PI / 2;
escena.add(mundo);

function etiqueta(texto, color = '#f2b705') {
  const c = document.createElement('canvas'); c.width = 256; c.height = 64;
  const x = c.getContext('2d');
  x.font = '600 34px Segoe UI, sans-serif'; x.fillStyle = color; x.textAlign = 'center'; x.textBaseline = 'middle';
  x.fillText(texto, 128, 32);
  const s = new THREE.Sprite(new THREE.SpriteMaterial({ map: new THREE.CanvasTexture(c), transparent: true, depthWrite: false }));
  s.scale.set(64, 16, 1); return s;
}
const flecha = new THREE.ArrowHelper(V(1, 0, 0), V(140, 0, 0.6), 55, 0xf2b705, 16, 12);
mundo.add(flecha);
const lblCabeza = etiqueta('Cabeza'); lblCabeza.position.set(222, 0, 6); mundo.add(lblCabeza);

// ── Modelo del perro (se usa dos veces: el real y el "fantasma" del fotograma anterior)
function crearModelo(fantasma) {
  const g = new THREE.Group(); g.matrixAutoUpdate = false; mundo.add(g);
  const mat = (color, extra = {}) => {
    const m = new THREE.MeshStandardMaterial({ color, roughness: 0.5, metalness: 0.15, ...extra });
    if (fantasma) Object.assign(m, { transparent: true, opacity: 0.17, depthWrite: false, emissive: new THREE.Color(0x8fb8ff), emissiveIntensity: 0.25 });
    return m;
  };
  const malla = (geo, m) => { const o = new THREE.Mesh(geo, m); o.castShadow = !fantasma; o.receiveShadow = !fantasma; g.add(o); return o; };
  const AMARILLO = 0xf2b705, OSCURO = 0x24272c, NEGRO = 0x111214, METAL = 0xb9bec4;

  const matCuerpo = mat(AMARILLO);
  malla(new RoundedBoxGeometry(176, 72, 30, 3, 5), matCuerpo).position.set(0, 0, 10);
  malla(new RoundedBoxGeometry(120, 64, 8, 2, 3), mat(0xdca504)).position.set(0, 0, 28);
  malla(new THREE.BoxGeometry(110, 73, 7), mat(OSCURO)).position.set(-6, 0, 4);          // franja de ventilas
  malla(new THREE.BoxGeometry(34, 73.4, 7), mat(0xeeeeee)).position.set(-6, 0, 16);       // panel de conectores
  malla(new RoundedBoxGeometry(8, 52, 28, 2, 2), mat(0x1d2a22)).position.set(92, 0, 14);   // placa del ultrasónico
  for (const y of [-13, 13]) {
    const ojo = malla(new THREE.CylinderGeometry(7.5, 7.5, 11, 24), mat(METAL, { metalness: 0.8, roughness: 0.3 }));
    ojo.rotation.z = Math.PI / 2; ojo.position.set(100, y, 15);
    const aro = malla(new THREE.TorusGeometry(9, 1.6, 8, 28), mat(0x2f7bff, { emissive: new THREE.Color(0x2f7bff), emissiveIntensity: fantasma ? 0.2 : 1.4 }));
    aro.rotation.y = Math.PI / 2; aro.position.set(96.5, y, 15);
  }

  const patas = PATAS.map(pt => {
    const amarillo = mat(AMARILLO), oscuro = mat(OSCURO), negro = mat(NEGRO), metal = mat(METAL, { metalness: 0.7, roughness: 0.35 });
    const yIn = pt.sy * (CAL.HY - 4), yMed = pt.sy * (CAL.HY + 2), yOut = pt.sy * (CAL.HY + 8);
    const disco = (r, h, m) => malla(new THREE.CylinderGeometry(r, r, h, 24), m);
    const barra = (ancho, grueso, m) => malla(new THREE.BoxGeometry(1, grueso, ancho), m);
    return {
      mats: [amarillo, oscuro, negro, metal], yIn, yMed, yOut,
      corona: disco(11, 6, oscuro), muslo: barra(15, 7, amarillo), brazo: barra(7, 4, oscuro),
      varilla: barra(3.5, 3, metal), nudo: disco(6.5, 10, oscuro), espinilla: barra(10, 8, negro),
      punta: barra(11, 9, negro), pie: malla(new THREE.SphereGeometry(6.5, 16, 12), negro),
    };
  });

  function barraEntre(o, a, b, y) {
    const dx = b.x - a.x, dz = b.z - a.z;
    o.position.set((a.x + b.x) / 2, y, (a.z + b.z) / 2);
    o.rotation.set(0, -Math.atan2(dz, dx), 0);
    o.scale.x = Math.max(Math.hypot(dx, dz), 0.01);
  }
  return {
    g, matCuerpo, patas,
    actualizar(res) {
      g.matrix.copy(res.M); g.matrixWorldNeedsUpdate = true;
      res.pts.forEach((q, i) => {
        const P = patas[i];
        P.corona.position.set(q.hombro.x, P.yIn, q.hombro.z);
        barraEntre(P.muslo, q.hombro, q.rodilla, P.yMed);
        barraEntre(P.brazo, q.hombro, q.brazo, P.yOut);
        barraEntre(P.varilla, q.brazo, q.talon, P.yOut);
        P.nudo.position.set(q.rodilla.x, P.yMed, q.rodilla.z);
        barraEntre(P.espinilla, q.talon, q.tobillo, P.yMed);
        barraEntre(P.punta, q.tobillo, q.pie, P.yMed);
        P.pie.position.set(q.pie.x, P.yMed, q.pie.z);
      });
    },
    marcar(patasMal, cuerpoMal) {          // tiñe de rojo lo que choca
      if (fantasma) return;
      patas.forEach((P, i) => P.mats.forEach(m => { m.emissive.set(patasMal.has(i) ? 0xff2020 : 0x000000); m.emissiveIntensity = 0.55; }));
      matCuerpo.emissive.set(cuerpoMal ? 0xff6a00 : 0x000000); matCuerpo.emissiveIntensity = 0.35;
    },
  };
}
const modelo = crearModelo(false);
const fantasma = crearModelo(true);

const lineaApoyo = new THREE.LineLoop(new THREE.BufferGeometry(), new THREE.LineBasicMaterial({ color: 0x3fb950 }));
mundo.add(lineaApoyo);
const marcaCM = new THREE.Mesh(new THREE.RingGeometry(5, 8.5, 28), new THREE.MeshBasicMaterial({ color: 0x3fb950, side: THREE.DoubleSide }));
mundo.add(marcaCM);

// ── Cámaras
const CAMARAS = {
  '34': [V(300, 210, 330), V(0, 55, 0)], lado: [V(0, 90, 520), V(0, 60, 0)],
  frente: [V(520, 100, 0), V(0, 60, 0)], arriba: [V(0, 600, 1), V(0, 0, 0)],
};
function ponerCamara(nombre) {
  const [pos, obj] = CAMARAS[nombre];
  camara.position.copy(pos); orbita.target.copy(obj); orbita.update();
  document.querySelectorAll('#camaras button').forEach(b => b.classList.toggle('activo', b.dataset.cam === nombre));
}
document.querySelectorAll('#camaras button').forEach(b => (b.onclick = () => ponerCamara(b.dataset.cam)));
orbita.addEventListener('start', () => document.querySelectorAll('#camaras button').forEach(b => b.classList.remove('activo')));

function redimensionar() {
  const r = lienzo.parentElement.getBoundingClientRect();
  render.setSize(r.width, r.height, false);
  camara.aspect = r.width / r.height; camara.updateProjectionMatrix();
}
addEventListener('resize', redimensionar);

// ═════════════════════════ Estado y deshacer ═════════════════════════
const $ = id => document.getElementById(id);
const CLAVE = 'mechdog_animaciones';
let fabrica = {};
let propias = JSON.parse(localStorage.getItem(CLAVE) || '{}');
let anim = { nombre: '', fotos: [] };        // fotos: [{s: [8 pulsos], t: ms}]
let sel = -1;
let libre = CAL.P0.slice();                  // pose cuando no hay fotograma seleccionado
let reproduccion = null;                     // {inicio, total, vel, bucle}
let tiempoVista = null;                      // ms al arrastrar la barra de tiempo
const poseActual = () => (sel >= 0 ? anim.fotos[sel].s : libre);
const total = () => anim.fotos.reduce((a, f) => a + f.t, 0);

const historial = [], rehacer = [];
const foto = () => JSON.stringify({ anim, sel, libre });
function recordar() { historial.push(foto()); if (historial.length > 150) historial.shift(); rehacer.length = 0; botonesHistorial(); }
function restaurar(txt) { ({ anim, sel, libre } = JSON.parse(txt)); $('txtNombre').value = anim.nombre; seleccionar(); }
function deshacer() { if (!historial.length) return; rehacer.push(foto()); restaurar(historial.pop()); botonesHistorial(); }
function rehacerUno() { if (!rehacer.length) return; historial.push(foto()); restaurar(rehacer.pop()); botonesHistorial(); }
function botonesHistorial() { $('btnDeshacer').disabled = !historial.length; $('btnRehacer').disabled = !rehacer.length; }
$('btnDeshacer').onclick = deshacer;
$('btnRehacer').onclick = rehacerUno;

// ═════════════════════════ Mostrar una pose ═════════════════════════
// Trayectoria del cuerpo: se simula la animación cada PASO ms, arrastrando la orientación de un instante al
// siguiente, para que el perro se mueva de forma continua como el real (y no salte entre posturas).
const PASO = 50;
let trayecto = { clave: null };
function trayectoria() {
  const conSuelo = $('chkApoyo').checked;
  const clave = conSuelo + JSON.stringify(anim.fotos);
  if (trayecto.clave === clave) return trayecto;
  const T = total(), estados = [], ladeos = [];
  let e = null;
  for (let t = 0; t <= T + PASO; t += PASO) {
    const r = analizar(poseEn(Math.min(t, T)), conSuelo, e);
    e = r.estado; estados.push(e); ladeos.push(r.equilibrio === 'ladeado');
  }
  trayecto = { clave, estados, ladeos };
  return trayecto;
}
function normalEn(ms) {             // orientación con la que el perro llega al instante ms
  if (ms == null || !$('chkApoyo').checked || !anim.fotos.length) return null;
  const tr = trayectoria(), i = Math.floor(ms / PASO) - 1;
  return i < 0 ? null : tr.estados[Math.min(i, tr.estados.length - 1)];
}
function seLadeaEntre(t0, t1) {     // ¿el perro se ladea en algún momento de este tramo?
  if (!$('chkApoyo').checked) return false;
  const tr = trayectoria();
  for (let i = Math.ceil(t0 / PASO); i <= Math.floor(t1 / PASO) && i < tr.ladeos.length; i++) if (tr.ladeos[i]) return true;
  return false;
}

const estado3d = $('estado3d');
function mostrarPose(p, ms = null) {
  const conSuelo = $('chkApoyo').checked;
  const r = analizar(p, conSuelo, normalEn(ms));
  modelo.actualizar(r);
  const patasMal = new Set(r.avisos.filter(a => a.nivel === 'mal').flatMap(a => a.patas || []));
  modelo.marcar(patasMal, r.avisos.some(a => a.nivel === 'mal' && a.cuerpo));

  lineaApoyo.visible = marcaCM.visible = conSuelo;
  lineaApoyo.geometry.setFromPoints(r.poli.map(v => V(v.x, v.y, 0.7)));
  marcaCM.position.set(r.cm.x, r.cm.y, 0.9);
  const color = { estable: 0x3fb950, limite: 0xf5a524, ladeado: 0xe5484d }[r.equilibrio];
  marcaCM.material.color.set(color); lineaApoyo.material.color.set(color);

  const lineas = [], pies = `${r.nApoyo} ${r.nApoyo === 1 ? 'pie' : 'pies'} en el suelo`;
  if (conSuelo) lineas.push({
    estable: `<div class="bien">Estable · ${pies}</div>`,
    limite: `<div class="aviso">Al límite del equilibrio · ${pies} (el centro de masa sale un poco del apoyo; el perro suele aguantar)</div>`,
    ladeado: `<div class="mal">Se ladea: el centro de masa queda muy fuera del apoyo · ${pies}</div>`,
  }[r.equilibrio]);
  else lineas.push('<div class="info">Suelo desactivado: el cuerpo queda fijo</div>');
  if (!r.avisos.some(a => a.nivel === 'mal')) lineas.push('<div class="bien">Sin choques</div>');
  r.avisos.forEach(a => lineas.push(`<div class="${a.nivel}">${a.texto}</div>`));
  estado3d.innerHTML = lineas.join('');
  document.querySelectorAll('.pata').forEach((el, i) => el.classList.toggle('mal', patasMal.has(i)));
  return r;
}
function mostrarFantasma() {
  const ver = $('chkFantasma').checked && !reproduccion && tiempoVista === null && sel >= 0;
  fantasma.g.visible = ver;
  if (!ver) return;
  const t = sel > 0 ? inicioFoto(sel - 1) : 0;
  fantasma.actualizar(analizar(sel > 0 ? anim.fotos[sel - 1].s : CAL.P0, $('chkApoyo').checked, normalEn(t)));
}
function refrescarVista() { mostrarPose(poseActual(), sel >= 0 ? inicioFoto(sel) : null); mostrarFantasma(); }

// ═════════════════════════ Deslizadores ═════════════════════════
const deslizadores = [];
function construirServos() {
  const cont = $('servos');
  PATAS.forEach(pt => {
    const t = document.createElement('div'); t.className = 'pata'; t.innerHTML = `<span>${pt.nombre}</span>`; cont.append(t);
    [pt.h, pt.k].forEach((i, j) => {
      const fila = document.createElement('div'); fila.className = 'servo';
      fila.innerHTML = `<label for="s${i}">${pt.art[j]} · S${i + 1}</label><input id="s${i}" type="range" min="500" max="2500" step="5"><div class="val"></div>`;
      const r = fila.querySelector('input');
      r.addEventListener('pointerdown', recordar);
      r.addEventListener('keydown', e => { if (e.key.startsWith('Arrow') && !e.repeat) recordar(); });
      r.addEventListener('input', () => cambiarServo(i, +r.value));
      r.addEventListener('dblclick', () => { recordar(); cambiarServo(i, CAL.P0[i]); });
      r.title = 'Doble clic: regresar a la pose de pie';
      deslizadores[i] = { r, v: fila.querySelector('.val') };
      cont.append(fila);
    });
  });
}
function cambiarServo(i, valor) {
  const p = poseActual();
  p[i] = limitar(valor);
  if ($('chkEspejo').checked && i in ESPEJO) p[ESPEJO[i]] = limitar(CAL.P0[ESPEJO[i]] - (p[i] - CAL.P0[i]));
  tiempoVista = null;
  refrescarServos(); refrescarVista(); pintarFotos(); vivo.enviar(p);
}
function refrescarServos() {
  const p = poseActual();
  deslizadores.forEach((d, i) => {
    d.r.value = p[i];
    const g = grados(p, i);
    d.v.innerHTML = `${g >= 0 ? '+' : '−'}${Math.abs(g).toFixed(0)}°<small>${p[i]} µs</small>`;
  });
  $('lblEditando').textContent = sel >= 0 ? `· fotograma ${sel + 1}` : '· pose libre';
}

// ═════════════════════════ Fotogramas ═════════════════════════
function revisarFoto(k) {                // choques durante la transición y velocidad
  const prev = k === 0 ? CAL.P0 : anim.fotos[k - 1].s, f = anim.fotos[k];
  const vel = Math.max(...f.s.map((v, i) => Math.abs(v - prev[i]))) / Math.max(f.t, 1);
  let choque = null;
  for (let u = 0.1; u <= 1.0001 && !choque; u += 0.1) {
    const r = analizar(prev.map((v, i) => v + (f.s[i] - v) * u), false);
    choque = r.avisos.find(a => a.nivel === 'mal');
  }
  const fin = inicioFoto(k);
  const cae = seLadeaEntre(fin - f.t, fin);
  return { vel, choque, cae };
}
function pintarFotos() {
  const ol = $('lstFotos'); ol.innerHTML = '';
  anim.fotos.forEach((f, k) => {
    const li = document.createElement('li');
    const rev = revisarFoto(k);
    li.className = (k === sel ? 'sel ' : '') + (rev.choque ? 'choque' : '');
    const marcas = [];
    if (rev.choque) marcas.push(`<span class="mal" title="${rev.choque.texto}">⛔ choque</span>`);
    if (rev.vel > CAL.VEL_MAX) marcas.push(`<span class="aviso" title="Los servos se moverían ${rev.vel.toFixed(1)} µs por ms">⚠ brusco</span>`);
    if (rev.cae) marcas.push('<span class="aviso" title="En esta pose el centro de masa queda muy fuera del apoyo y el perro se inclina">⚠ se ladea</span>');
    li.innerHTML = `<span class="num">${k + 1}</span><input type="number" min="50" max="10000" step="50" value="${f.t}" title="Duración del movimiento hacia este fotograma"> ms
      <span class="esp">${marcas.join(' ')}</span>
      <button class="mini" data-a="subir" title="Subir">↑</button><button class="mini" data-a="bajar" title="Bajar">↓</button>
      <button class="mini" data-a="dup" title="Duplicar">⧉</button><button class="mini" data-a="borrar" title="Borrar">✕</button>`;
    li.addEventListener('click', e => {
      if (e.target.tagName === 'INPUT') return;
      const a = e.target.dataset.a;
      if (a) recordar();
      if (a === 'subir' && k > 0) { [anim.fotos[k - 1], anim.fotos[k]] = [anim.fotos[k], anim.fotos[k - 1]]; sel = k - 1; }
      else if (a === 'bajar' && k < anim.fotos.length - 1) { [anim.fotos[k + 1], anim.fotos[k]] = [anim.fotos[k], anim.fotos[k + 1]]; sel = k + 1; }
      else if (a === 'dup') { anim.fotos.splice(k + 1, 0, { s: f.s.slice(), t: f.t }); sel = k + 1; }
      else if (a === 'borrar') { anim.fotos.splice(k, 1); sel = Math.min(sel, anim.fotos.length - 1); }
      else if (!a) sel = sel === k ? -1 : k;
      seleccionar();
    });
    const inp = li.querySelector('input');
    inp.addEventListener('focus', recordar);
    inp.addEventListener('change', () => { f.t = Math.max(50, Math.min(10000, Math.round(+inp.value || 500))); pintarFotos(); actualizarTiempo(); });
    ol.append(li);
  });
  $('lblTotal').textContent = anim.fotos.length ? `· ${anim.fotos.length} · ${(total() / 1000).toFixed(1)} s` : '· vacía';
  $('ayudaFotos').hidden = anim.fotos.length > 0 && sel >= 0;
}
function seleccionar() {
  tiempoVista = null;
  pintarFotos(); refrescarServos(); refrescarVista(); actualizarTiempo(); vivo.enviar(poseActual());
}
$('btnAgregar').onclick = () => {
  recordar();
  const pos = sel >= 0 ? sel + 1 : anim.fotos.length;
  anim.fotos.splice(pos, 0, { s: poseActual().slice(), t: sel >= 0 ? anim.fotos[sel].t : 500 });
  sel = pos; seleccionar();
};
$('btnPie').onclick = () => { recordar(); const p = poseActual(); CAL.P0.forEach((v, i) => (p[i] = v)); seleccionar(); };

// ═════════════════════════ Biblioteca ═════════════════════════
const aFotos = lista => lista.map(f => ({ s: f.Servos.slice(0, 8).map(limitar), t: f.Duration }));
const aFirmware = fotos => fotos.map(f => ({ Servos: [...f.s, 0, 0], Duration: f.t }));
const esc = t => t.replace(/[&<>"]/g, c => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;' }[c]));
function pintarSelector(valor = '') {
  const propiasOrd = Object.keys(propias).sort((a, b) => a.localeCompare(b, 'es'));
  const fabOrd = Object.keys(fabrica).sort((a, b) => (NOMBRES_FABRICA[a] || a).localeCompare(NOMBRES_FABRICA[b] || b, 'es'));
  $('selAnim').innerHTML = '<option value="">— Elige una animación —</option>' +
    (propiasOrd.length ? `<optgroup label="Mis animaciones">${propiasOrd.map(n => `<option value="p:${esc(n)}">${esc(n)}</option>`).join('')}</optgroup>` : '') +
    `<optgroup label="De fábrica (se abre una copia)">${fabOrd.map(n => `<option value="f:${n}">${NOMBRES_FABRICA[n] || n}</option>`).join('')}</optgroup>`;
  $('selAnim').value = valor;
}
$('selAnim').onchange = e => {
  const v = e.target.value; if (!v) return;
  const nombre = v.slice(2);
  recordar();
  anim = v[0] === 'p' ? { nombre, fotos: aFotos(propias[nombre]) }
    : { nombre: `${NOMBRES_FABRICA[nombre] || nombre} (copia)`, fotos: aFotos(fabrica[nombre]) };
  $('txtNombre').value = anim.nombre; sel = -1; libre = CAL.P0.slice(); seleccionar();
};
$('btnNueva').onclick = () => {
  recordar();
  anim = { nombre: '', fotos: [] }; $('txtNombre').value = ''; sel = -1; libre = CAL.P0.slice();
  pintarSelector(); seleccionar(); $('txtNombre').focus();
};
$('txtNombre').oninput = e => (anim.nombre = e.target.value);
$('btnGuardar').onclick = () => {
  const n = $('txtNombre').value.trim();
  if (!n) { $('txtNombre').focus(); return aviso('Escribe un nombre para la animación.'); }
  if (!anim.fotos.length) return aviso('La animación no tiene fotogramas.');
  if (propias[n] && $('selAnim').value !== 'p:' + n && !confirm(`Ya existe "${n}". ¿Reemplazarla?`)) return;
  anim.nombre = n; propias[n] = aFirmware(anim.fotos);
  localStorage.setItem(CLAVE, JSON.stringify(propias)); pintarSelector('p:' + n);
  aviso(`Guardada "${n}".`);
};
$('btnBorrar').onclick = () => {
  const n = $('txtNombre').value.trim();
  if (!propias[n]) return aviso('Solo puedes borrar animaciones tuyas ya guardadas.');
  if (!confirm(`¿Borrar "${n}" de tus animaciones?`)) return;
  delete propias[n]; localStorage.setItem(CLAVE, JSON.stringify(propias)); $('btnNueva').onclick();
};
$('btnExportar').onclick = () => {
  const datos = {};
  for (const [n, l] of Object.entries(propias)) datos[idFirmware(n)] = l;
  if (anim.fotos.length) datos[idFirmware(anim.nombre || 'animacion')] = aFirmware(anim.fotos);
  if (!Object.keys(datos).length) return aviso('No hay animaciones para exportar.');
  const a = document.createElement('a');
  a.href = URL.createObjectURL(new Blob([JSON.stringify(datos, null, 1)], { type: 'application/json' }));
  a.download = 'animaciones_mechdog.json'; a.click();
};
$('filImportar').onchange = async e => {
  const f = e.target.files[0]; if (!f) return;
  try {
    let n = 0;
    for (const [k, lista] of Object.entries(JSON.parse(await f.text())))
      if (Array.isArray(lista) && lista.every(x => Array.isArray(x.Servos) && x.Duration)) { propias[k] = lista; n++; }
    localStorage.setItem(CLAVE, JSON.stringify(propias)); pintarSelector();
    aviso(`Importé ${n} animación(es).`);
  } catch (err) { aviso('No pude leer ese archivo: ' + err.message); }
  e.target.value = '';
};

// ═════════════════════════ Línea de tiempo y vista previa ═════════════════════════
function poseEn(ms) {                    // interpolación lineal, como el servo
  let ant = CAL.P0, t0 = 0;
  for (const f of anim.fotos) {
    if (ms < t0 + f.t) { const u = (ms - t0) / f.t; return f.s.map((v, i) => ant[i] + (v - ant[i]) * u); }
    t0 += f.t; ant = f.s;
  }
  return ant.slice();
}
function inicioFoto(k) { let t = 0; for (let i = 0; i <= k; i++) t += anim.fotos[i].t; return t; }
function actualizarTiempo(ms) {
  const T = total();
  if (ms === undefined) ms = tiempoVista ?? (sel >= 0 ? inicioFoto(sel) : 0);
  $('rngTiempo').max = Math.max(T, 1); $('rngTiempo').value = ms;
  $('lblTiempo').textContent = `${(ms / 1000).toFixed(1)} / ${(T / 1000).toFixed(1)} s`;
}
function reproducir3d(sincronizado = false) {
  if (!anim.fotos.length) return aviso('Agrega fotogramas para reproducir.');
  reproduccion = { inicio: performance.now(), total: total(), vel: sincronizado ? 1 : +$('selVel').value,
    bucle: !sincronizado && $('chkBucle').checked };
  $('btnPlay3d').textContent = '❚❚'; fantasma.g.visible = false;
}
function detener3d() {
  reproduccion = null; $('btnPlay3d').textContent = '▶';
  tiempoVista = null; refrescarVista(); actualizarTiempo();
}
$('btnPlay3d').onclick = () => (reproduccion ? detener3d() : reproducir3d());
$('rngTiempo').addEventListener('input', e => {
  if (reproduccion) { reproduccion = null; $('btnPlay3d').textContent = '▶'; }
  tiempoVista = +e.target.value; fantasma.g.visible = false;
  mostrarPose(poseEn(tiempoVista), tiempoVista); actualizarTiempo(tiempoVista);
});
$('btnAlto').onclick = async () => { detener3d(); await perro.alto(); };
['chkApoyo', 'chkFantasma'].forEach(id => $(id).addEventListener('change', () => { refrescarVista(); pintarFotos(); }));

addEventListener('keydown', e => {
  const enCampo = ['INPUT', 'SELECT', 'TEXTAREA'].includes(e.target.tagName) && e.target.type !== 'range' && e.target.type !== 'checkbox';
  if ((e.ctrlKey || e.metaKey) && e.key.toLowerCase() === 'z' && !enCampo) { e.preventDefault(); e.shiftKey ? rehacerUno() : deshacer(); }
  else if ((e.ctrlKey || e.metaKey) && e.key.toLowerCase() === 'y' && !enCampo) { e.preventDefault(); rehacerUno(); }
  else if (e.code === 'Space' && !enCampo) { e.preventDefault(); $('btnPlay3d').click(); }
});

function ciclo(ahora) {
  if (reproduccion) {
    let ms = (ahora - reproduccion.inicio) * reproduccion.vel;
    if (ms >= reproduccion.total) {
      if (reproduccion.bucle) { reproduccion.inicio = ahora; ms = 0; }
      else { mostrarPose(poseEn(reproduccion.total), reproduccion.total); actualizarTiempo(reproduccion.total); reproduccion = null; $('btnPlay3d').textContent = '▶'; }
    }
    if (reproduccion) { mostrarPose(poseEn(ms), ms); actualizarTiempo(ms); }
  }
  orbita.update();
  render.render(escena, camara);
  requestAnimationFrame(ciclo);
}

// ═════════════════════════ Avisos breves ═════════════════════════
let temporizadorAviso;
function aviso(txt) {
  estadoPerro(txt, null, true);
  clearTimeout(temporizadorAviso);
  temporizadorAviso = setTimeout(() => estadoPerro(ultimoEstado.txt, ultimoEstado.luz), 3500);
}

// ═════════════════════════ Perro por USB (REPL de MicroPython) ═════════════════════════
const espera = ms => new Promise(r => setTimeout(r, ms));
const AYUDANTE = `import HW_MechDog,time
_d=HW_MechDog.__global_dog or HW_MechDog.MechDog()
_P0=${JSON.stringify(CAL.P0)}
_VSEG=${CAL.VEL_SEGURA}
_VMAX=${CAL.VEL_TOPE}
def _sa(p,t,v=_VSEG):
  c=_d.read_all_servo()
  m=max(abs(int(p[i])-c[i]) for i in range(8))
  t=max(int(t),int(m/v))
  for i in range(8): _d.set_servo(i+1,int(p[i]),t)
  return t
def _cp(F):
  for s,t in F:
    time.sleep_ms(_sa(s,t,_VMAX))
print(_d.read_all_servo())`;

const perro = {
  puerto: null, escritor: null, lector: null, buf: '', cola: Promise.resolve(), ocupado: false,
  // Dos formas de hablar con el puerto: el "puente" de servidor.py (no reinicia al perro) o Web Serial del
  // navegador (al abrir activa RTS y reinicia el ESP32: solo se usa si el puente no está).
  puente: false,
  async escribir(txt) {
    if (this.puente) {
      const r = await fetch('/serie/escribir', { method: 'POST', body: new TextEncoder().encode(txt) });
      if (!r.ok) throw new Error(await r.text());
    } else await this.escritor.write(new TextEncoder().encode(txt));
  },
  async leer() {
    const dec = new TextDecoder();
    if (this.puente) {
      while (this.puerto) {
        try {
          const r = await fetch('/serie/leer', { cache: 'no-store' });
          if (!r.ok) break;
          this.buf += dec.decode(new Uint8Array(await r.arrayBuffer()), { stream: true });
        } catch { break; }
      }
      return;
    }
    this.lector = this.puerto.readable.getReader();
    try { for (;;) { const { value, done } = await this.lector.read(); if (done) break; this.buf += dec.decode(value, { stream: true }); } }
    catch { /* puerto cerrado */ }
  },
  async esperar(patron, ms) {
    const fin = performance.now() + ms;
    for (;;) {
      const i = this.buf.indexOf(patron);
      if (i >= 0) { const r = this.buf.slice(0, i); this.buf = this.buf.slice(i + patron.length); return r; }
      if (performance.now() > fin) throw new Error('el perro no respondió a tiempo');
      await espera(10);
    }
  },
  async entrarRaw() {
    for (let n = 0; n < 4; n++) {
      await this.escribir('\r\x03\x03'); await espera(500); this.buf = '';
      await this.escribir('\x01');
      try { await this.esperar('raw REPL; CTRL-B to exit\r\n>', 2500); return; } catch { /* reintenta */ }
    }
    throw new Error('no pude tomar el control (¿está prendido el perro?)');
  },
  exec(codigo, ms = 5000) {               // en cola: una orden a la vez
    const tarea = this.cola.then(async () => {
      this.ocupado = true;
      try {
        await this.escribir(codigo + '\x04');
        await this.esperar('OK', 3000);
        const sal = await this.esperar('\x04', ms);
        const err = await this.esperar('\x04', ms);
        await this.esperar('>', 3000);
        if (err.trim()) throw new Error(err.trim().split('\n').at(-1));
        return sal;
      } finally { this.ocupado = false; }
    });
    this.cola = tarea.catch(() => {});
    return tarea;
  },
  async conectar() {
    let r = null;
    try { r = await fetch('/serie/abrir', { method: 'POST' }); } catch { /* sin puente */ }
    if (r && r.ok) {
      this.puente = true; this.puerto = await r.text();
      this.leer();
    } else if (r && ![404, 405, 501].includes(r.status)) {   // 405: página en línea (GitHub Pages), 501: servidor sin pyserial
      throw new Error(await r.text());
    } else {
      if (!('serial' in navigator)) throw new Error('usa Chrome o Edge (Web Serial), o abre el editor con Abrir_editor_animaciones.bat');
      this.puente = false;
      this.puerto = await navigator.serial.requestPort({ filters: [{ usbVendorId: 0x1a86 }] });   // adaptador CH340
      await this.puerto.open({ baudRate: 115200 });
      await this.puerto.setSignals({ requestToSend: false });
      await this.puerto.setSignals({ dataTerminalReady: false });
      this.escritor = this.puerto.writable.getWriter();
      this.leer();
      await espera(1500);                  // aquí el ESP32 se reinicia al abrir el puerto: se espera a que arranque
    }
    await this.entrarRaw();
    return await this.exec(AYUDANTE, 15000);
  },
  async alto() { if (this.puerto && this.ocupado) await this.escribir('\x03'); },
  // Suelta el perro SIN reiniciarlo (el Bluetooth de fábrica sigue funcionando mientras se usa el USB):
  // lo lleva despacio a su pose de siempre, sale del modo de control y cierra el puerto.
  async soltar(aPie = true) {
    if (aPie) try { const t = parseInt(await this.exec('print(_sa(_P0,0))', 8000), 10) || 0; await espera(t + 100); } catch { }
    try { await this.escribir('\x02'); await espera(100); } catch { }
    if (this.puente) {
      try { await fetch('/serie/cerrar', { method: 'POST' }); } catch { }
    } else {
      try { await this.lector?.cancel(); } catch { }
      try { this.escritor?.releaseLock(); } catch { }
      try { await this.puerto.close(); } catch { }
    }
    this.puerto = null; this.buf = ''; this.cola = Promise.resolve();
  },
};

const vivo = {
  pendiente: null, enviando: false,
  enviar(p) {
    if (!perro.puerto || !$('chkVivo').checked || reproduccion) return;
    this.pendiente = p.map(limitar);
    if (!this.enviando) this.bombear();
  },
  async bombear() {
    this.enviando = true;
    while (this.pendiente) {
      const p = this.pendiente; this.pendiente = null;
      try { await perro.exec(`_sa(${JSON.stringify(p)},150)`); } catch (e) { estadoPerro('Error: ' + e.message, 'error'); }
      await espera(60);
    }
    this.enviando = false;
  },
};

let ultimoEstado = { txt: 'Sin conectar.', luz: '' };
function estadoPerro(txt, luz = '', temporal = false) {
  if (!temporal) ultimoEstado = { txt, luz: luz ?? '' };
  $('estadoPerro').textContent = txt;
  if (luz !== null) $('luzPerro').className = 'luz ' + (luz || '');
}
function botonesPerro(on) {
  $('btnConectar').disabled = on; $('btnSoltar').disabled = !on;
  $('btnPlayPerro').disabled = !on; $('chkVivo').disabled = !on; $('btnSubirTrucos').disabled = !on;
  if (!on) $('chkVivo').checked = false;
}
$('btnConectar').onclick = async () => {
  try {
    estadoPerro('Conectando… (puede tardar unos segundos)', 'ocupado');
    await perro.conectar();
    botonesPerro(true);
    estadoPerro('Conectado. Evita mover al perro desde la app mientras editas: los dos le darían órdenes a la vez.', 'on');
  } catch (e) {
    const cancelado = e.name === 'NotFoundError';
    estadoPerro(cancelado ? 'No elegiste ningún puerto.' : 'No se pudo conectar: ' + e.message, cancelado ? '' : 'error');
    if (perro.puerto) await perro.soltar(false);
  }
};
$('btnSoltar').onclick = async () => {
  estadoPerro('Regresando despacio a la pose de pie…', 'ocupado');
  await perro.soltar(); botonesPerro(false);
  estadoPerro('Perro soltado (sin reiniciarlo): sigue respondiendo a la app por Bluetooth.', '');
};
$('chkVivo').onchange = e => e.target.checked && vivo.enviar(poseActual());
$('btnPlayPerro').onclick = async () => {
  if (!anim.fotos.length) return aviso('Agrega fotogramas para reproducir.');
  const revs = anim.fotos.map((_, k) => revisarFoto(k));
  const choques = revs.filter(r => r.choque).length, bruscos = revs.filter(r => r.vel > CAL.VEL_MAX).length;
  if (choques && !confirm(`${choques} fotograma(s) tienen choques entre piezas. Podrías forzar los servos. ¿Reproducir de todos modos?`)) return;
  if (!choques && bruscos && !confirm(`${bruscos} fotograma(s) mueven los servos muy rápido. ¿Reproducir de todos modos?`)) return;
  const F = anim.fotos.map(f => [f.s.map(limitar), Math.round(f.t)]);
  // Las animaciones empiezan de pie: primero lo lleva ahí a velocidad segura.
  estadoPerro('Llevando al perro a la pose de pie…', 'ocupado');
  try {
    const t = parseInt(await perro.exec('print(_sa(_P0,0))', 8000), 10) || 0;
    await espera(t + 150);
    estadoPerro('Reproduciendo en el perro…', 'ocupado');
    reproducir3d(true);
    // Cada fotograma puede alargarse por el tope de velocidad: el peor caso es 2000 µs / VEL_TOPE.
    const peor = F.reduce((a, [, t]) => a + Math.max(t, 2000 / CAL.VEL_TOPE), 0);
    await perro.exec(`_cp(${JSON.stringify(F)})`, Math.ceil(peor) + 8000);
    estadoPerro('Listo.', 'on');
  }
  catch (e) { estadoPerro(/KeyboardInterrupt/.test(e.message) ? 'Detenido.' : 'Error: ' + e.message, /KeyboardInterrupt/.test(e.message) ? 'on' : 'error'); }
};

// Guarda tus animaciones dentro del perro (/mis_animaciones.json) para reproducirlas desde la app con el
// firmware de IArgos (trucos.py). Se escribe a un temporal y se renombra: nunca queda un archivo a medias.
$('btnSubirTrucos').onclick = async () => {
  const datos = {};
  for (const [n, l] of Object.entries(propias)) datos[idFirmware(n)] = l.map(x => ({ Servos: x.Servos.map(v => v ? limitar(v) : 0), Duration: Math.round(x.Duration) }));
  const nombres = Object.keys(datos).sort();
  if (!nombres.length) return aviso('Primero guarda al menos una animación (botón Guardar).');
  if (!confirm(`Voy a guardar ${nombres.length} animación(es) en el perro: ${nombres.join(', ')}.\nReemplaza las que ya tenía guardadas. ¿Continuar?`)) return;
  const js = JSON.stringify(datos);
  try {
    estadoPerro('Guardando animaciones en el perro…', 'ocupado');
    await perro.exec("_f=open('/mis_animaciones.tmp','w')");
    for (let i = 0; i < js.length; i += 400) await perro.exec(`_f.write(${JSON.stringify(js.slice(i, i + 400))})`);
    const r = await perro.exec("_f.close()\nimport os\ntry:\n os.remove('/mis_animaciones.json')\nexcept OSError:\n pass\nos.rename('/mis_animaciones.tmp','/mis_animaciones.json')\nprint(len(open('/mis_animaciones.json').read()))", 8000);
    if (parseInt(r, 10) !== js.length) throw new Error(`el archivo quedó de ${r.trim()} bytes y debían ser ${js.length}`);
    estadoPerro(`Listo: ${nombres.length} animación(es) en el perro. En la app: Juegos y extras → Mis animaciones → Buscar.`, 'on');
  } catch (e) { estadoPerro('No se pudo guardar: ' + e.message, 'error'); }
};
// ═════════════════════════ Calibración contra el perro real ═════════════════════════
// Abre la página con #calibrar: compara el cabeceo y alabeo simulados de las animaciones de fábrica con los
// medidos por el sensor del perro (animaciones/imu/*.txt) y ajusta los parámetros dudosos.
async function calibrar() {
  const reales = {};
  for (const n of Object.keys(fabrica)) {
    const r = await fetch(`../imu/${n}.txt`); if (!r.ok) continue;
    const ls = (await r.text()).trim().split('\n').map(l => l.trim().split(/\s+/).map(Number)).filter(v => v.length === 4);
    const ang = ls.map(([t, x, y, z]) => [t, Math.atan2(x, z) / RAD, Math.atan2(y, z) / RAD]);
    const bc = (ang[0][1] + ang[1][1]) / 2, ba = (ang[0][2] + ang[1][2]) / 2;
    reales[n] = ang.map(([t, c, a]) => [t, c - bc, a - ba]);
  }
  const guardada = anim;
  let signo = 1;
  function evaluar() {
    const por = {}; let sc = 0, sa = 0, k = 0;
    for (const n in reales) {
      anim = { fotos: aFotos(fabrica[n]) }; trayecto.clave = null;
      const tr = trayectoria();
      let ec = 0, ea = 0;
      for (const [t, c, a] of reales[n]) {
        const { n: v } = tr.estados[Math.min(Math.round(t / PASO), tr.estados.length - 1)];
        ec += Math.abs(Math.atan2(v.x, v.z) / RAD - c);
        ea += Math.abs(signo * Math.atan2(v.y, v.z) / RAD - a);
      }
      por[n] = [ec / reales[n].length, ea / reales[n].length]; sc += ec; sa += ea; k += reales[n].length;
    }
    // Objetivo: cada animación pesa igual y se castiga la peor, para no sacrificar ninguna.
    const errs = Object.values(por).map(([c, a]) => c + a);
    const total = errs.reduce((x, y) => x + y, 0) / errs.length + 0.5 * Math.max(...errs);
    return { total, cab: sc / k, alab: sa / k, por, peor: Math.max(...errs) };
  }
  const lineas = [];
  const foto = (titulo, e) => {
    lineas.push(`== ${titulo}: error medio cabeceo ${e.cab.toFixed(1)}°, alabeo ${e.alab.toFixed(1)}°`);
    for (const [n, [c, a]] of Object.entries(e.por)) lineas.push(`   ${n.padEnd(18)} cab ${c.toFixed(1).padStart(5)}°  alab ${a.toFixed(1).padStart(5)}°`);
  };
  const e1 = evaluar(); signo = -1; const e2 = evaluar();
  if (e1.alab < e2.alab) signo = 1;
  lineas.push(`signo del alabeo: ${signo}`);
  let mejor = evaluar();
  foto('Antes de calibrar', mejor);
  const P = {
    G: { get: () => CAL.G, set: v => (CAL.G = v), vals: [0.075, 0.08, 0.085, 0.09, 0.095, 0.1, 0.105] },
    CMx: { get: () => CAL.CM[0], set: v => (CAL.CM[0] = v), vals: [-25, -15, -8, 0, 8, 15] },
    CMz: { get: () => CAL.CM[2], set: v => (CAL.CM[2] = v), vals: [-5, 5, 12, 20, 30] },
    MARGEN_CAIDA: { get: () => CAL.MARGEN_CAIDA, set: v => (CAL.MARGEN_CAIDA = v), vals: [0, 10, 20, 35, 60] },
    CONO: { get: () => CAL.CONO, set: v => (CAL.CONO = v), vals: [10, 18, 25, 35, 50] },
    SUBIDA: { get: () => CAL.SUBIDA, set: v => (CAL.SUBIDA = v), vals: [0, 0.02, 0.1, 0.5, 1e9] },
  };
  // Búsqueda completa en los 4 parámetros principales…
  const prin = ['G', 'CMx', 'CMz', 'MARGEN_CAIDA'], ini = prin.map(k => P[k].get());
  let mejorCombo = ini;
  (function barrer(i, combo) {
    if (i === prin.length) {
      combo.forEach((v, j) => P[prin[j]].set(v));
      const e = evaluar();
      if (e.total < mejor.total - 1e-6) { mejor = e; mejorCombo = combo.slice(); }
      return;
    }
    for (const v of P[prin[i]].vals) barrer(i + 1, [...combo, v]);
  })(0, []);
  mejorCombo.forEach((v, j) => P[prin[j]].set(v));
  lineas.push(`búsqueda completa: ${prin.map((k, j) => `${k}=${mejorCombo[j]}`).join(', ')}  (objetivo ${mejor.total.toFixed(2)}, peor ${mejor.peor.toFixed(1)}°)`);
  // …y luego ajuste fino de uno en uno de todos.
  for (let ronda = 1; ronda <= 2; ronda++) {
    for (const [nombre, p] of Object.entries(P)) {
      let mejorV = p.get();
      for (const v of p.vals) {
        p.set(v); const e = evaluar();
        if (e.total < mejor.total - 1e-6) { mejor = e; mejorV = v; }
      }
      p.set(mejorV);
      lineas.push(`ronda ${ronda}: ${nombre} = ${mejorV}  (error total ${mejor.total.toFixed(2)})`);
    }
  }
  foto('Después de calibrar', mejor);
  lineas.push('PARAMETROS ' + JSON.stringify({ G: CAL.G, CM: CAL.CM, MARGEN_CAIDA: CAL.MARGEN_CAIDA, CONO: CAL.CONO, SUBIDA: CAL.SUBIDA, signo }));
  anim = guardada; trayecto.clave = null;
  const pre = document.createElement('pre'); pre.id = 'datos'; pre.textContent = lineas.join('\n');
  document.body.append(pre);
}

// ═════════════════════════ Arranque ═════════════════════════
construirServos();
redimensionar();
ponerCamara('34');
botonesHistorial();
fetch('../acciones_fabrica.json').then(r => r.json()).then(d => {
  fabrica = d; pintarSelector();
  if (location.hash === '#calibrar') calibrar();
  const m = decodeURIComponent(location.hash).match(/^#(\w+)(?:@(\d+))?(?:&(\w+))?$/);   // p. ej. #sit_dowm@1000&lado
  if (m && fabrica[m[1]]) {
    $('selAnim').value = 'f:' + m[1]; $('selAnim').onchange({ target: $('selAnim') });
    if (m[2]) { tiempoVista = +m[2]; mostrarPose(poseEn(tiempoVista), tiempoVista); actualizarTiempo(tiempoVista); fantasma.g.visible = false; }
    if (m[3] && CAMARAS[m[3]]) ponerCamara(m[3]);
    if (m[3] === 'datos') {        // diagnóstico: cabeceo y alabeo (grados) del modelo cada PASO ms
      const pre = document.createElement('pre'); pre.id = 'datos';
      const tr = trayectoria(), T = total();
      pre.textContent = tr.estados.map(({ n }, i) => {
        const r = analizar(poseEn(Math.min(i * PASO, T)), true, i ? tr.estados[i - 1] : null);
        const tocan = r.pts.flatMap((q, k) => ['pie', 'tobillo', 'rodilla', 'talon']
          .filter(c => q[c].clone().applyMatrix4(r.M).z < 4).map(c => c + k));
        return `${i * PASO} ${(Math.atan2(n.x, n.z) / RAD).toFixed(1)} ${(Math.atan2(n.y, n.z) / RAD).toFixed(1)} ${tocan.join(',')}`;
      }).join('\n');
      document.body.append(pre);
    }
  }
})
  .catch(() => { pintarSelector(); aviso('No encontré acciones_fabrica.json'); });
seleccionar();
requestAnimationFrame(ciclo);

// Estado de solo lectura para el tutorial (tutorial.js)
window.editorMechDog = {
  get anim() { return anim; }, get sel() { return sel; }, get reproduciendo() { return !!reproduccion; },
  get propias() { return propias; }, P0: CAL.P0,
};
