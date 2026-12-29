"""Run on a clean Android 16 emulator only. Installs test APK and writes sample preferences."""
import re
import subprocess
import sys
import xml.etree.ElementTree as ET

serial, apk = sys.argv[1:]
if not re.fullmatch('emulator-[0-9]+', serial):
    raise SystemExit('Expected a disposable emulator serial')

def adb(*args):
    return subprocess.check_output(['adb', '-s', serial, *args], timeout=45).decode()

def screen():
    xml = adb('exec-out', 'uiautomator', 'dump', '/dev/tty')
    root = ET.fromstring(xml[:xml.index('</hierarchy>')+12])
    return {node.get('text'): list(map(int,re.findall(r'\d+',node.get('bounds'))))
            for node in root.iter('node') if node.get('text')}

def tap(label):
    x,y,r,b = screen()[label]
    adb('shell', 'input', 'tap', str((x+r)//2), str((y+b)//2))

pkg = 'net.jeonghyeon.g2'
print(adb('install','-r','-g',apk))
print(adb('shell','am','start','-W','-n',pkg+'/.MainActivity'))
tap('음성 · AI')
if '음성 인식  /  STT' not in screen(): raise RuntimeError('Voice screen')
adb('shell','input','swipe','540','2100','540','550','300')
tap('인사해=안녕하세요\n지도 열어=app:com.google.android.apps.maps')
adb('shell','input text hello=OK; input keyevent BACK')
tap('음성 · AI 설정 저장')
tap('지금 몇 시야')
adb('shell','input text hello; input keyevent BACK')
tap('테스트 보내기')
if 'OK' not in screen(): raise RuntimeError('Local answer missing')
if 'ServiceRecord' in adb('shell','dumpsys','activity','services',pkg): raise RuntimeError('Service still active')
tap('메뉴')
for title in ['내 카드 · 발표 대본','알림 · 길안내 전달']:
    tap(title)
    labels = screen()
    if not labels or title in labels or pkg not in adb('shell','dumpsys','activity','top'): raise RuntimeError(title)
    adb('shell','input','keyevent','BACK')
print('PASS local shortcut, idle teardown, page and mirror activities')
