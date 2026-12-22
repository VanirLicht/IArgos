"""Entrena al MechDog a caminar en simulación (MJX + PPO de Brax) pensando en pasarlo al perro real.

Lo que ve el controlador es solo lo que el perro real puede medir:
  acelerómetro y giroscopio (con ruido), las últimas órdenes a los servos y la velocidad pedida.
Lo que controla: los 8 servos a 50 Hz, con el tope de velocidad de seguridad (8 µs/ms).
Durante el entrenamiento varía peso, fricción y fuerza de los servos, para que no dependa de un modelo exacto.

Uso:  python entrenar.py [pasos_millones]      → guarda politica.pkl y entrenamiento.log
"""
import functools, os, pickle, sys, time
os.environ.setdefault("XLA_PYTHON_CLIENT_PREALLOCATE", "false")
os.environ.setdefault("XLA_PYTHON_CLIENT_ALLOCATOR", "platform")

import jax
import jax.numpy as jp

# Compatibilidad: Brax 0.14 usa dos funciones que JAX 0.12 ya quitó. Con una sola tarjeta equivalen a apilar.
def _replicar(x, dispositivos):
    return jax.tree.map(lambda a: jax.device_put(jp.stack([jp.asarray(a)] * len(dispositivos)), dispositivos[0]), x)
def _repartir(trozos, dispositivos):
    return jax.tree.map(lambda *a: jax.device_put(jp.stack(a), dispositivos[0]), *trozos)
for _n, _f in (("device_put_replicated", _replicar), ("device_put_sharded", _repartir)):
    try:
        getattr(jax, _n)
    except AttributeError:
        setattr(jax, _n, _f)
import mujoco
from mujoco import mjx
from brax.envs.base import PipelineEnv, State
from brax.io import mjcf as brax_mjcf
from brax.training.agents.ppo import train as ppo
from brax.training.agents.ppo import networks as ppo_red

import mechdog

AQUI = os.path.dirname(os.path.abspath(__file__))
DT_SIM = 0.002                 # s por paso de física
N_SUB = 10                     # 10 × 2 ms = 20 ms por decisión (50 Hz)
ESCALA_ACCION = 0.5            # rad: cuánto puede alejarse cada servo de la pose de pie
TOPE = 8 * 20 * mechdog.G * jp.pi / 180      # 8 µs/ms × 20 ms × 0.08 °/µs = 12.8° por decisión
VEL_MAX = 0.12                 # m/s pedidos como máximo


def modelo_mj():
    xml = mechdog.mjcf(mechdog.construir().body_ipos[1].tolist())
    xml = xml.replace('timestep="0.001"', f'timestep="{DT_SIM}"')
    return mujoco.MjModel.from_xml_string(xml)


class Caminar(PipelineEnv):
    def __init__(self, **kw):
        m = modelo_mj()
        self._m = m
        sys_ = brax_mjcf.load_model(m)
        super().__init__(sys=sys_, backend="mjx", n_frames=N_SUB, **kw)
        self._pie = jp.array(mechdog.pulsos_a_angulos(mechdog.P0))
        self._q0 = jp.zeros(m.nq).at[3].set(1.0).at[2].set(0.083).at[7:].set(self._pie)
        self._acel = m.sensor("acel").adr[0]
        self._giro = m.sensor("giro").adr[0]
        self._pies = jp.array([m.geom(f"pie_{n}").id for n in ("di", "ti", "dd", "td")])

    # ── reinicio ──
    def reset(self, rng):
        r1, r2, r3 = jax.random.split(rng, 3)
        q = self._q0.at[7:].add(jax.random.uniform(r1, (8,), minval=-0.05, maxval=0.05))
        ps = self.pipeline_init(q, jp.zeros(self._m.nv))
        cmd = jax.random.uniform(r2, (), minval=0.0, maxval=VEL_MAX)
        cmd = jp.where(jax.random.uniform(r3) < 0.15, 0.0, cmd)     # a veces: quedarse quieto
        info = dict(cmd=cmd, objetivo=self._pie, rng=r1, pasos=0, aire=jp.zeros(4))
        obs = self._obs(ps, info, r1)
        cero = jp.zeros(())
        met = dict(vel=cero, seguir=cero, caido=cero)
        return State(ps, obs, cero, cero, met, info)

    # ── un paso de 20 ms ──
    def step(self, s, accion):
        info = dict(s.info)
        rng, rr = jax.random.split(info["rng"])
        deseado = self._pie + ESCALA_ACCION * accion
        objetivo = info["objetivo"] + jp.clip(deseado - info["objetivo"], -TOPE, TOPE)   # tope de velocidad
        ps = self.pipeline_step(s.pipeline_state, objetivo)

        R = ps.xmat[1]
        v = R.T @ ps.qvel[:3]                       # velocidad en ejes del cuerpo
        w = ps.qvel[3:6]
        arriba = R[2, 2]                            # 1 = nivelado
        altura = ps.xpos[1, 2]
        cmd = info["cmd"]

        # Pies en el suelo (para premiar pasos de verdad y no arrastrarse)
        contacto = ps.geom_xpos[self._pies][:, 2] < 0.0055
        aire = jp.where(contacto, 0.0, info["aire"] + 0.02)
        pisada = contacto & (info["aire"] > 0)
        r_aire = jp.sum((info["aire"] - 0.08) * pisada) * (cmd > 0.02)

        seguir = jp.exp(-((v[0] - cmd) ** 2) / 0.03 ** 2)
        r = (1.5 * seguir
             + 0.5 * jp.exp(-(v[1] ** 2 + w[2] ** 2 * 0.01) / 0.03 ** 2) * 0.3
             + 1.0 * r_aire
             - 0.5 * (1 - arriba)
             - 0.02 * jp.sum((objetivo - info["objetivo"]) ** 2) / TOPE ** 2 * 0.1
             - 0.05 * w[0] ** 2 - 0.05 * w[1] ** 2
             - 2.0 * jp.maximum(0.055 - altura, 0) / 0.02)
        caido = (arriba < 0.5) | (altura < 0.035)
        r = jp.where(caido, -5.0, r)

        info.update(objetivo=objetivo, rng=rng, pasos=info["pasos"] + 1, aire=aire)
        obs = self._obs(ps, info, rr)
        met = dict(s.metrics); met.update(vel=v[0], seguir=seguir, caido=caido.astype(float))
        return s.replace(pipeline_state=ps, obs=obs, reward=r, done=caido.astype(float), metrics=met, info=info)

    def _obs(self, ps, info, rng):
        r1, r2 = jax.random.split(rng)
        acel = ps.sensordata[self._acel:self._acel + 3] / 9.81 + 0.05 * jax.random.normal(r1, (3,))
        giro = ps.sensordata[self._giro:self._giro + 3] + 0.1 * jax.random.normal(r2, (3,))
        return jp.concatenate([acel, giro * 0.25, (info["objetivo"] - self._pie) / ESCALA_ACCION,
                               jp.array([info["cmd"] / VEL_MAX])])


def aleatorizar(sys_, rng):
    """Cada copia del perro con su propia fricción, peso y fuerza de servos."""
    @jax.vmap
    def una(r):
        r1, r2, r3 = jax.random.split(r, 3)
        fric = sys_.geom_friction.at[:, 0].set(jax.random.uniform(r1, (), minval=0.3, maxval=1.0))
        masa = sys_.body_mass.at[1].multiply(jax.random.uniform(r2, (), minval=0.8, maxval=1.25))
        k = jax.random.uniform(r3, (), minval=0.7, maxval=1.3)
        gan = sys_.actuator_gainprm.at[:, 0].multiply(k)
        ses = sys_.actuator_biasprm.at[:, 1].multiply(k)
        return fric, masa, gan, ses
    fric, masa, gan, ses = una(rng)          # rng: una semilla por copia del perro
    ejes = jax.tree_util.tree_map(lambda x: None, sys_)
    ejes = ejes.tree_replace({"geom_friction": 0, "body_mass": 0, "actuator_gainprm": 0, "actuator_biasprm": 0})
    s = sys_.tree_replace({"geom_friction": fric, "body_mass": masa, "actuator_gainprm": gan, "actuator_biasprm": ses})
    return s, ejes


if __name__ == "__main__":
    millones = float(sys.argv[1]) if len(sys.argv) > 1 else 20
    log = open(os.path.join(AQUI, "entrenamiento.log"), "w")
    t0 = time.time()

    def progreso(pasos, m):
        linea = (f"{time.time() - t0:6.0f} s  pasos {pasos / 1e6:6.2f} M  recompensa {m.get('eval/episode_reward', 0):7.2f}"
                 f"  vel {m.get('eval/episode_vel', 0) / 500:6.3f} m/s  caídas {m.get('eval/episode_caido', 0):.2f}")
        print(linea, flush=True); log.write(linea + "\n"); log.flush()

    env = Caminar()
    hacer_inf, params, _ = ppo.train(
        environment=env, num_timesteps=int(millones * 1e6), episode_length=500, num_envs=1024,
        batch_size=256, num_minibatches=16, unroll_length=20, num_updates_per_batch=4,
        learning_rate=3e-4, entropy_cost=1e-2, discounting=0.97, reward_scaling=1.0,
        normalize_observations=True, action_repeat=1, num_evals=11, seed=0,
        randomization_fn=aleatorizar,
        network_factory=functools.partial(ppo_red.make_ppo_networks, policy_hidden_layer_sizes=(64, 64),
                                          value_hidden_layer_sizes=(128, 128)),
        progress_fn=progreso)
    pickle.dump(params, open(os.path.join(AQUI, "politica.pkl"), "wb"))
    print("guardado politica.pkl", flush=True)
