import subprocess as S, re, time, os, io, traceback, datetime as D
from PIL import Image
import xml.etree.ElementTree as ET
P='com.leepy0.aanavi'; os.makedirs('shots',exist_ok=True); n=0
def adb(*a,b=False,ok=True):
    r=S.run(['adb',*a],capture_output=True,timeout=90)
    if not ok and r.returncode: print('ADB',a,r.stderr.decode()[-300:])
    return r.stdout if b else r.stdout.decode(errors='replace')
def sh(c): return adb('shell',c)
def shot(name):
    global n; n+=1
    i=Image.open(io.BytesIO(adb('exec-out','screencap','-p',b=True))).convert('RGB')
    i.thumbnail((540,1200)); i.save(f'shots/{n:02d}-{name}.jpg',quality=72); print('shot',name,flush=True)
def nodes():
    for _ in range(4):
        sh('uiautomator dump /sdcard/u.xml'); x=adb('exec-out','cat','/sdcard/u.xml')
        try: return list(ET.fromstring(x).iter('node'))
        except Exception: time.sleep(1)
    return []
def c(e):
    a,b,x,y=map(int,re.findall(r'\d+',e.get('bounds'))); return (a+x)//2,(b+y)//2
def find(t,exact=False):
    f=[e for e in nodes() for v in (e.get('text'),e.get('content-desc')) if v and (v==t if exact else t in v)]
    return f
def calm():
    f=find('Wait',True)
    if f and find("isn't responding"): x,y=c(f[0]); sh(f'input tap {x} {y}'); time.sleep(4)
def tap(*ts,exact=False,wait=1.5,must=True,last=False):
    for _ in range(3):
        for t in ts:
            f=find(t,exact)
            if f:
                x,y=c(f[-1 if last else 0]); sh(f'input tap {x} {y}'); time.sleep(wait); return True
        calm(); time.sleep(1)
    if must: print('NOT FOUND',ts, [e.get('text') or e.get('content-desc') for e in nodes() if e.get('text') or e.get('content-desc')])
    return False
def down(k=1):
    for _ in range(k): sh('input swipe 540 1700 540 700 250'); time.sleep(.8)
def up(k=3):
    for _ in range(k): sh('input swipe 540 800 540 1900 150'); time.sleep(.5)
def start(): sh(f'am force-stop {P}'); sh(f'am start -n {P}/.MainActivity'); time.sleep(4); calm()
def geo(la,lo): adb('emu','geo','fix',str(lo),str(la)); time.sleep(2)
def step(f):
    try: f()
    except Exception: traceback.print_exc()
adb('wait-for-device')
while sh('getprop sys.boot_completed').strip()!='1': time.sleep(2)
time.sleep(45); sh('settings put system screen_off_timeout 1800000'); sh('input keyevent 82'); sh('settings put global window_animation_scale 0'); sh('settings put global transition_animation_scale 0'); sh('settings put global animator_duration_scale 0')
sh('settings put system time_12_24 12'); sh('setprop persist.sys.timezone Asia/Seoul'); sh('cmd alarm set-timezone Asia/Seoul')
print(adb('install','-r','app/build/outputs/apk/play/debug/app-play-debug.apk',ok=False))
sh('cmd locale set-app-locales '+P+' --locales ko-KR')
def first():
    geo(37.5665,126.9780); start(); shot('first-permission')
    tap('알림 허용'); shot('notif-permission'); tap('Allow','허용',exact=True); shot('home-loc'); tap('장소 추가'); shot('places-empty')
    tap('지금 위치 추가'); shot('loc-permission'); tap('While using','앱 사용 중에만 허용'); time.sleep(6); shot('name-new')
    print('focused',[e.get('text') for e in nodes() if e.get('focused')=='true'])
    if find('저장',True):
        sh('input text Station'); shot('name-typed'); tap('저장',exact=True); shot('places-one')
    tap('주소나 장소 이름'); shot('search-keyboard'); sh('input text Gangnam%sStation'); sh('input keyevent 66'); time.sleep(5); shot('search-result'); sh('input keyevent 4'); time.sleep(1); shot('search-note'); tap('지금 위치 추가'); time.sleep(3); shot('dup-name'); tap('취소',exact=True); start()
def seed():
    sh(f'am force-stop {P}')
    now=int(time.time()*1000); H=(37.5000,127.0000); W=(37.5665,126.9780); G=(37.5400,127.0500); X=(37.5172,127.0473); M=(37.5200,127.0300)
    key=lambda p:'%.5f,%.5f'%p
    pl='\n'.join([f'{H[0]}\t{H[1]}\t집\t',f'{W[0]}\t{W[1]}\t회사\t',f'{G[0]}\t{G[1]}\t헬스장\t',f'{M[0]}\t{M[1]}\t이천 하이닉스 정문 앞 공영주차장\t',f'37.3000\t127.2000\t부모님 댁\t',f'37.6000\t127.1000\t카페\th'])
    kst=D.timezone(D.timedelta(hours=9)); today=D.datetime.now(kst).replace(minute=0,second=0,microsecond=0)
    ev=[]
    def trip(t,a,b,pick=True,rank=1,mins=35):
        s=int(t.timestamp()*1000)
        if s+mins*60000>now-600000: return
        ev.append((s,'C',a)); 
        if pick: ev.append((s+10000,'P',key(b),rank))
        ev.append((s+mins*60000,'D',b))
    for d in range(14,-1,-1):
        day=today-D.timedelta(days=d)
        trip(day.replace(hour=8,minute=5),H,W)
        trip(day.replace(hour=(today.hour-2)%24 if today.hour>11 else 18),W,G if d%3==0 else H,rank=1+(d%3==0))
        if d in (3,6,9): trip(day.replace(hour=21),H,X,pick=False)
        if d in (3,6,9): trip(day.replace(hour=22),X,H)
    return pl,ev
exec(open('ci-review/fmt.py').read())
def restore():
    pl,ev=seed(); write(pl,ev); start(); tap('설정',exact=True); shot('settings-warn'); tap('기록 가져오기'); time.sleep(3)
    if not find('aa_navi_backup'): tap('Show roots','루트 표시',must=False); tap('Downloads','다운로드',must=False)
    shot('picker'); tap('aa_navi_backup.txt',exact=True); time.sleep(2); shot('import-confirm'); tap('파일 내용으로 바꾸기'); sh('input keyevent 4'); time.sleep(1); geo(37.5665,126.9780); start(); shot('home')
def tour(tag=''):
    down(); shot('home-bottom'+tag); up(1); tap('장소',exact=True,last=True); shot('places'+tag); down(); shot('places-bottom'+tag); up(1)
    tap('기록',exact=True,last=True); time.sleep(1); shot('record'+tag); tap('설정',exact=True); shot('settings'+tag); down(); tap('시험 도구'); shot('tools'+tag); down(3); shot('tools-bottom'+tag); sh('input keyevent 4'); time.sleep(.7); sh('input keyevent 4'); time.sleep(.7)
def manage():
    tap('장소',exact=True,last=True); tap('헬스장 관리'); shot('menu'); tap('아이콘 바꾸기'); shot('icons'); tap('카페',exact=True,last=True); shot('icon-changed'); tap('헬스장 관리'); tap('추천에서 빼기'); shot('hidden'); tap('헬스장 관리'); tap('다시 추천하기'); tap('헬스장 관리'); tap('삭제',exact=True); shot('delete'); tap('취소'); tap('추천',exact=True,last=True)
def always():
    tap('안내 보기',must=False) or (tap('설정',exact=True),tap('위치',exact=True)); shot('always-notice'); tap('동의하고 계속'); time.sleep(2); shot('always-system'); tap('Allow all the time','항상 허용'); sh('input keyevent 4'); time.sleep(1); start(); shot('after-always'); tap('나중에'); shot('car-later')
def drive():
    tap('설정',exact=True); down(); tap('시험 도구'); down(); tap('차 없이 연결'); sh('input keyevent 3'); geo(37.5665,126.9780); time.sleep(3.5); shot('popup-phone'); time.sleep(9); 
    for i in range(3): time.sleep(2.5); shot(f'name-notif-{i}')
    sh('cmd statusbar expand-notifications'); time.sleep(2); shot('shade'); tap('이름 입력','이름 입력'.upper(),must=False); time.sleep(1); shot('reply'); sh('input text Office'); 
    tap('Send','보내기',must=False); time.sleep(.5); shot('reply-sent'); sh('cmd statusbar collapse'); start(); tap('장소',exact=True,last=True); down(); shot('places-named'); tap('Office',must=False)
    print(sh('logcat -d -s AANAVI')[-4000:])
def looks():
    sh('cmd uimode night yes'); time.sleep(3); start(); shot('dark-home'); tap('장소',exact=True,last=True); shot('dark-places'); tap('기록',exact=True,last=True); shot('dark-record'); tap('설정',exact=True); shot('dark-settings'); sh('cmd uimode night no'); time.sleep(2)
    sh('settings put system font_scale 2.0'); time.sleep(3); start(); shot('big-home'); tap('장소',exact=True,last=True); shot('big-places'); tap('기록',exact=True,last=True); shot('big-record'); sh('settings put system font_scale 1.0'); time.sleep(3)
    sh('settings put system accelerometer_rotation 0'); sh('settings put system user_rotation 1'); time.sleep(3); start(); shot('land-home'); tap('장소',exact=True,last=True); shot('land-places'); sh('settings put system user_rotation 0')
    sh('wm size 720x1280'); sh('wm density 320'); time.sleep(3); start(); shot('small-home'); sh('wm size reset'); sh('wm density reset')
import sys
if sys.argv[1]=='a': fs=(first,restore,tour,manage)
else:
    for x in ('POST_NOTIFICATIONS','ACCESS_FINE_LOCATION','ACCESS_COARSE_LOCATION','BLUETOOTH_CONNECT'): sh(f'pm grant {P} android.permission.{x}')
    fs=(restore,always,drive,looks)
for f in fs: print('==',f.__name__,flush=True); step(f)
print(sh('logcat -d -b crash')[-4000:])
