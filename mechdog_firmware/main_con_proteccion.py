
# Hiwonder MechDog
# MicroPython - APP Bluetooth and WIFI control

import Hiwonder
import time
import Hiwonder_IIC
from Hiwonder_BLE import BLE
from Hiwonder_WIFI import WIFI_CL
from HW_MechDog import MechDog
import machine

WIFI_NAME = "hiwonder_node" #WiFi SSID
WIFI_PASSWORD = "hiwonder"  #WiFi PASSWORD
BLE_NAME = "mechdog_{:02X}".format(machine.unique_id()[5])
wifi = WIFI_CL(WIFI_NAME, WIFI_PASSWORD)
ble = BLE(3 ,BLE_NAME)

def on_ble_connected():
    print("BLE is connected.")
    wifi.disconnect_wifi()

def on_ble_disconnected():
    print("BLE is disconnected.")
    time.sleep(1)
    wifi.connect_wifi()

ble.connected_callback = on_ble_connected
ble.disconnected_callback = on_ble_disconnected

_BLE_REC_DATA = 0
_COMMAND = 0
_SEND_DATA = 0
_DATA = 0
_distance = 0
_SONER_DISTANCE = 0
_self_balancing_flag = 0
_RUN_STEP = 0
_obstacle_avoidance_flag = 0
_Pitch_angle = 0
_Roll_angle = 0
_ACTION_TYPE = 0
_ACTION_NUM = 0
_RUN_DIR = 0
_REC_PARSE_VALUE = []
_High_mm = 0
_is_ble = 0
_VEL = 1.0   # IArgos: velocidad de la marcha (CMD|7|1..3|$ = tortuga / normal / rapido)

mac = machine.unique_id()
doghw = MechDog()

wifi.connect_wifi()
time.sleep(1)

i2c1 = Hiwonder_IIC.IIC(1)
i2csonar = Hiwonder_IIC.I2CSonar(i2c1)
led = Hiwonder.LED()
led.on()
time.sleep(0.1)

def start_main():
  global ble
  global _BLE_REC_DATA
  global _COMMAND
  global _SEND_DATA
  global _DATA
  global _distance
  global _SONER_DISTANCE
  global _self_balancing_flag
  global _RUN_STEP
  global _obstacle_avoidance_flag
  global _Pitch_angle
  global _Roll_angle
  global doghw
  global _ACTION_TYPE
  global _ACTION_NUM
  global _RUN_DIR
  global _REC_PARSE_VALUE
  global _High_mm
  global _is_ble
  global _VEL

  dir_flag = 1
  while True:
    if ble.is_connected():
      _is_ble = 1
      led.off()
      if ble.contains_data("CMD"):
        _BLE_REC_DATA = ble.read_uart_cmd()
        if not _BLE_REC_DATA:
          time.sleep(0.1)
          continue
        _REC_PARSE_VALUE = ble.parse_uart_cmd(_BLE_REC_DATA)
        _COMMAND = _REC_PARSE_VALUE[0]
        _COMMAND = int(_COMMAND)
        if (_COMMAND==6):
          _SEND_DATA = "CMD|6|{}|$".format(Hiwonder.Battery_power())
          ble.send_data(_SEND_DATA)
          continue
        if (_COMMAND==7):   # IArgos: velocidad
          _VEL = {1: 0.55, 2: 1.0, 3: 1.2}.get(int(_REC_PARSE_VALUE[1]), 1.0)
          continue
        if (_COMMAND==8):   # IArgos: nombre de la animacion propia n ("" si no existe)
          try:
            import trucos
            _n = int(_REC_PARSE_VALUE[1])
            ble.send_data("CMD|8|{}|{}|$".format(_n, trucos.nombre(_n)))
          except Exception as e:
            print("trucos:", e)
          continue
        if (_COMMAND==4):
          _DATA = int(_REC_PARSE_VALUE[1])
          if (_DATA==1):
            _distance = round((_SONER_DISTANCE*10))
            if (_distance>5000):
              _distance = 5000
            _SEND_DATA = "CMD|4|{}|$".format(_distance)
            ble.send_data(_SEND_DATA)
          elif ((_DATA==2) and (_self_balancing_flag==0)):
            if ((int(_REC_PARSE_VALUE[2]))==1):
              doghw.set_default_pose()
              _Pitch_angle = 0
              _Roll_angle = 0
              _High_mm = 0
              time.sleep(1)
              _RUN_STEP = 41
            else:
              _RUN_STEP = 40
          elif (_DATA==3):
            try:   # IArgos: un ETIMEDOUT del bus I2C aqui mataba el hilo del Bluetooth (ni el alto entraba)
              i2csonar.setRGB(0,(int(_REC_PARSE_VALUE[2])),(int(_REC_PARSE_VALUE[3])),(int(_REC_PARSE_VALUE[4])))
            except Exception as e:
              print("luz:", e)
          continue
        if ((_COMMAND==1) and (_obstacle_avoidance_flag==0)):
          _DATA = int(_REC_PARSE_VALUE[1])
          if (_DATA==3):
            _DATA = int(_REC_PARSE_VALUE[2])
            if (_DATA==1):
              doghw.set_default_pose()
              _Pitch_angle = 0
              _Roll_angle = 0
              _High_mm = 0
              time.sleep(1)
              _RUN_STEP = 131
            else:
              _RUN_STEP = 130
          if ((_obstacle_avoidance_flag==0) and (_self_balancing_flag==0)):
            if (_DATA==1):
              _DATA = int(_REC_PARSE_VALUE[2])
              if (_DATA==1):
                if (_Roll_angle<17):
                  _Roll_angle+=1
                  doghw.transform([0, 0, 0], [-1, 0, 0], 80)
              else:
                if (_Roll_angle>-17):
                  _Roll_angle-=1
                  doghw.transform([0, 0, 0], [1, 0, 0], 80)
            if (_DATA==2):
              _DATA = int(_REC_PARSE_VALUE[2])
              if (_DATA==1):
                if (_Pitch_angle<17):
                  _Pitch_angle+=1
                  doghw.transform([0, 0, 0], [0, 1, 0], 80)
              else:
                if (_Pitch_angle>-17):
                  _Pitch_angle-=1
                  doghw.transform([0, 0, 0], [0, -1, 0], 80)
            if (_DATA==4):
              _DATA = int(_REC_PARSE_VALUE[2])
              if (_DATA==1):
                if (_High_mm < 15):
                  _High_mm += 1
                  doghw.transform([0, 0, 1], [0, 0, 0], 80)
              else:
                if _High_mm > -25:
                  _High_mm -= 1
                  doghw.transform([0, 0, -1], [0, 0, 0], 80)
            if (_DATA==5):
              doghw.set_default_pose()
              _Pitch_angle = 0
              _Roll_angle = 0
              _High_mm = 0
              time.sleep(1)
            continue
        if (_COMMAND==2) and (_obstacle_avoidance_flag==0) and (_self_balancing_flag==0):
          _RUN_STEP = 2
          _ACTION_TYPE = int(_REC_PARSE_VALUE[1])
          _ACTION_NUM = int(_REC_PARSE_VALUE[2])
        if (_COMMAND==3) and (_obstacle_avoidance_flag==0) and (_self_balancing_flag==0):
          _RUN_STEP = 3
          _RUN_DIR = int(_REC_PARSE_VALUE[1])
          if _RUN_DIR < 6:
            if dir_flag != 1:
              dir_flag = 1
              doghw.transform([10 , 0 , 0] , [0 , 0 , 0] , 100)
          else:
            if dir_flag != -1:
              dir_flag = -1
              doghw.transform([-10 , 0 , 0] , [0 , 0 , 0] , 100)
      else:
        time.sleep(0.05)
    else: # deal with WIFI data
      _is_ble = 0
      led.on()
      if wifi.wlan.isconnected() and wifi.listenSocket:
          wifi_data = wifi.read_data()
          if wifi_data:
            if "CMD" in wifi_data:
              _BLE_REC_DATA = wifi.read_uart_cmd(wifi_data)
              if not _BLE_REC_DATA:
                time.sleep(0.1)
                continue
              _REC_PARSE_VALUE = wifi.parse_uart_cmd(_BLE_REC_DATA)
              _COMMAND = _REC_PARSE_VALUE[0]
              _COMMAND = int(_COMMAND)
              if _COMMAND == 0:
                wifi.send_ID()
              elif _COMMAND == 2:
                _RUN_STEP = 2
                _ACTION_TYPE = int(_REC_PARSE_VALUE[1])
                _ACTION_NUM = int(_REC_PARSE_VALUE[2])
      else:
        wifi.wait_connect()
        time.sleep(0.1)

def start_main1():
  global ble
  global _SONER_DISTANCE
  global _self_balancing_flag
  global _RUN_STEP
  global _obstacle_avoidance_flag
  global doghw
  global _ACTION_TYPE
  global _ACTION_NUM
  global _RUN_DIR
  global i2csonar
  global _Pitch_angle
  global _Roll_angle
  global _High_mm
  global _VEL

  step = 0
  while True:
    if (step==0):
      step = _RUN_STEP
      _RUN_STEP = 0
      time.sleep(0.05)
    else:
      if (step==41) and _paseo_nuevo():   # modo paseo de proteccion.py (si no carga, queda el de fabrica)
        step = 0
      if (step==41):
        _obstacle_avoidance_flag = 1
        forward_flag = 1
        while True:
          if ((_RUN_STEP==40) or (_obstacle_avoidance_flag==0)) or (_is_ble == 0):
            _obstacle_avoidance_flag = 0
            doghw.move(0,0)
            i2csonar.setRGB(0,0x33,0x33,0xff)
            if forward_flag == 0:
                forward_flag = 1
                doghw.transform([10 , 0 , 0] , [0 , 0 , 0] , 100)
            time.sleep(1)
            break
          if (_SONER_DISTANCE<10):
            i2csonar.setRGB(0,0xff,0x00,0x00)
            if forward_flag == 1:
              forward_flag = 0
              doghw.transform([-10 , 0 , 0] , [0 , 0 , 0] , 100)
            doghw.move(-40,0)
            for count in range(30):
              if (_RUN_STEP==40) or (_is_ble == 0):
                break
              time.sleep(0.1)
          else:
            if forward_flag == 0:
                forward_flag = 1
                doghw.transform([10 , 0 , 0] , [0 , 0 , 0] , 100)
            if (_SONER_DISTANCE<40):
              i2csonar.setRGB(0,0xff,0xcc,0x00)
              doghw.move(80,-50)
              for count in range(50):
                if (_RUN_STEP==40) or (_is_ble == 0):
                  break
                time.sleep(0.1)
            else:
              i2csonar.setRGB(0,0xcc,0x33,0xcc)
              doghw.move(120,0)
          time.sleep(0.02)
      if (step==131):
        _self_balancing_flag = 1
        doghw.homeostasis(True)
        time.sleep(2)
        while True:
          if (_RUN_STEP==130) or (_is_ble == 0):
            _self_balancing_flag = 0
            doghw.homeostasis(False)
            time.sleep(2)
            break
          if not (doghw.read_homeostasis_status()):
            ble.send_data("CMD|1|3|0|$")
            _self_balancing_flag = 0
            break
      if (step==2):
        if (_ACTION_TYPE==1):
          doghw.set_default_pose(duration = 500)
          _Pitch_angle = 0
          _Roll_angle = 0
          _High_mm = 0
          time.sleep(1)
          dong_zuo_zu_yun_xing(_ACTION_NUM)
        elif (_ACTION_TYPE==3):   # IArgos: animacion propia del editor (/mis_animaciones.json)
          try:
            import trucos
            trucos.reproducir(doghw, _ACTION_NUM, lambda: _is_ble == 1 and _RUN_STEP == 0)
          except Exception as e:
            print("trucos:", e)
          _Pitch_angle = 0
          _Roll_angle = 0
          _High_mm = 0
        else:
          doghw.set_default_pose(duration = 500)
          _Pitch_angle = 0
          _Roll_angle = 0
          _High_mm = 0
          time.sleep(1)
          try:
            doghw.action_run(str(_ACTION_NUM))
          except:
            print("run action err.")
      if (step==3):
        while True:
          if (_RUN_DIR==0) or (_is_ble == 0):
            doghw.move(0,0)
            break
          elif (_RUN_DIR==1):
            doghw.move(int(80*_VEL),-40)
          elif (_RUN_DIR==2):
            doghw.move(int(90*_VEL),-25)
          elif (_RUN_DIR==3):
            doghw.move(int(120*_VEL),0)
          elif (_RUN_DIR==4):
            doghw.move(int(90*_VEL),25)
          elif (_RUN_DIR==5):
            doghw.move(int(80*_VEL),40)
          elif (_RUN_DIR==6):
            doghw.move(int(-40*min(_VEL,1.0)),-20)
          elif (_RUN_DIR==7):
            doghw.move(int(-40*min(_VEL,1.0)),0)
          elif (_RUN_DIR==8):
            doghw.move(int(-40*min(_VEL,1.0)),20)
          time.sleep_ms(50)
      step = 0

action_list = { 1:"left_foot_kick" ,  2:"right_foot_kick" ,   3:"stand_four_legs",
                4:"sit_dowm" ,        5:"go_prone" ,          6:"stand_two_legs" ,
                7:"handshake" ,       8:"scrape_a_bow" ,      9:"nodding_motion" ,
                10:"boxing" ,         11:"stretch_oneself" ,  12:"pee" ,
                13:"press_up" ,       14:"rotation_pitch" ,   15:"rotation_roll" }

def dong_zuo_zu_yun_xing(dong_zuo):
  global doghw
  if (dong_zuo <= 15):
    try:
      doghw.action_run(action_list[dong_zuo])
    except:
      print("run action err.")
    time.sleep(2)

_SONAR_FALLAS = 0

def start_main2():
  global _SONER_DISTANCE, _SONAR_FALLAS
  global i2csonar
  time.sleep(2)
  while True:
    try:   # IArgos: un ETIMEDOUT mataba este hilo y el perro se quedaba con la ultima distancia para siempre
      _SONER_DISTANCE = i2csonar.getDistance()
      _SONAR_FALLAS = 0
    except Exception as e:
      _SONAR_FALLAS += 1   # el paseo se detiene si llega a 12 (~1 s sin ver)
      print("sonar:", e)
    time.sleep(0.08)

def _paseo_nuevo():
  global _obstacle_avoidance_flag
  try:
    import proteccion
  except Exception as e:
    print("paseo:", e)
    return False
  try:
    proteccion.paseo(globals())
  except Exception as e:
    print("paseo:", e)
    doghw.move(0, 0)
    _obstacle_avoidance_flag = 0
  time.sleep(1)
  return True

# IArgos: si un hilo truena (bus I2C, orden mal formada) se detiene la marcha y el hilo vuelve a empezar
def _siempre(f):
  global _RUN_DIR, _obstacle_avoidance_flag, _self_balancing_flag
  while True:
    try:
      f()
    except Exception as e:
      print("hilo:", e)
      _RUN_DIR = 0
      _obstacle_avoidance_flag = 0
      _self_balancing_flag = 0
      try:
        doghw.move(0, 0)
      except Exception:
        pass
    time.sleep(0.1)

Hiwonder.startMain(lambda: _siempre(start_main))
Hiwonder.startMain(lambda: _siempre(start_main1))
Hiwonder.startMain(lambda: _siempre(start_main2))

# Proteccion contra choques y caidas (MechDog_IA/mechdog_firmware/proteccion.py)
try:
  import proteccion
  Hiwonder.startMain(lambda: _siempre(lambda: proteccion.vigilar(globals())))
except Exception as e:
  print("proteccion:", e)
