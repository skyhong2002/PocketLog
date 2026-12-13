from http.server import ThreadingHTTPServer, BaseHTTPRequestHandler
from pathlib import Path
from urllib.parse import urlsplit,parse_qs
from datetime import datetime,timedelta
from zoneinfo import ZoneInfo
import base64,json,time,mimetypes
import argparse
parser = argparse.ArgumentParser(description='Loopback-only synthetic PocketLog reading fixture; no real journal or model calls.')
parser.add_argument('--web-root', type=Path, default=Path(__file__).resolve().parents[2] / 'server/web')
parser.add_argument('--output', type=Path, required=True, help='Scratch directory for the frozen clock and optional mode file')
parser.add_argument('--port', type=int, default=18790)
parser.add_argument('--image', type=Path, required=True, help='Synthetic screenshot JPEG or WebP')
args = parser.parse_args()
ROOT=args.web_root.resolve(); BASE=args.output.resolve(); BASE.mkdir(parents=True,exist_ok=True)
clock=BASE/'clock'; NOW=int(clock.read_text()) if clock.exists() else int(time.time()*1000); clock.write_text(str(NOW))
zone=ZoneInfo('Asia/Taipei'); today=(datetime.fromtimestamp(NOW/1000,zone)-timedelta(hours=4)).date()
def start(d): return int(datetime.combine(d,datetime.min.time(),zone).timestamp()*1000)+4*3600000
cats=[dict(id=i,name=n,color=c,role=r) for i,n,c,r in [('work','工作','#b9a4ed','focus'),('learning','學習','#87bcb4','focus'),('rest','休息','#80bda1','neutral'),('social','社交','#d6c4df','neutral'),('unsorted','未分類','#b1a797','neutral')]]
workspace=dict(revision=1,onboarding_version=1,categories=cats,rules=[],apps=[],theme='light')
allcards=[]
for delta,count in [(0,24),(-1,3),(-2,12),(-3,8),(-5,5)]:
 d=today+timedelta(days=delta); base=start(d)
 for i in range(count):
  at=base+(4*60+i*17)*60000; cat=cats[i%4]['id']; title=['整理花園改造提案與採買清單','研究台灣原生植物與排水設計','午間散步，整理今天的思緒','與夥伴核對工作安排'][i%4]
  if i==12: title='核對出貨清單與下週排程'
  card=dict(id=f'd{delta}-c{i}',app='org.example.notes',title=title,summary='先比較兩份合成清單的品項、數量和交期，再記下待確認的變更。這是可公開的測試資料，沒有真實日誌。'+('長內容測試：保留原文，回到卡片後繼續閱讀。'*15 if i==12 else ''),category=cat,start_ms=at,end_ms=at+12*60000,source='user' if i==12 else 'ai',screen_derived=True,replay_linked=True,capture_gaps=[])
  allcards.append(card)
class Handler(BaseHTTPRequestHandler):
 def log_message(self,*a): pass
 def do_GET(self):
  u=urlsplit(self.path); q=parse_qs(u.query); p=u.path; code=200
  if p.startswith('/v1/'):
   mode=(BASE/'mode').read_text().strip() if (BASE/'mode').exists() else 'normal'
   if mode.startswith('loading') and p in ('/v1/timeline','/v1/overview'): time.sleep(4)
   if (mode in ('error','loading-error') and p in ('/v1/timeline','/v1/overview')) or (mode=='image-error' and p.startswith('/v1/replay/')):
    self.send_response(503);self.send_header('Content-Type','application/json');self.end_headers();self.wfile.write(b'{}');return
   lo=int(q.get('from_ms',[0])[0]); hi=int(q.get('to_ms',[NOW+1])[0]); cards=[c for c in allcards if c['start_ms']<hi and c['end_ms']>lo]
   # Match the native three-card overlap case without changing the default sparse fixture.
   if mode=='overlap' and p=='/v1/timeline' and lo==start(today-timedelta(days=1)):
    base=lo+(4*60+30)*60000
    cards=[dict(card,start_ms=base+offset*60000,end_ms=base+(offset+length)*60000,
                screen_derived=False,source='ai' if i==0 else 'app_only',
                title=['整理專案與今天的計畫','研究資料與閱讀筆記：較長的繁體中文活動標題','午間散步與休息'][i])
           for i,(card,offset,length) in enumerate(zip(cards,[0,15,90],[55,45,30]))]
   if p=='/v1/workspace': data=workspace
   elif p=='/v1/status': data=dict(schema_version=1,analysis='disabled',pending_context=0,api=dict(version=1,capabilities=['timeline']),status='ok')
   elif p=='/v1/ai': data=dict(enabled=False,automatic_summaries=False)
   elif p=='/v1/collection': data=dict(paused=False)
   elif p=='/v1/devices': data=dict(devices=[])
   elif p=='/v1/timeline': data=dict(cards=cards,activities=[],checkins=[],reflections=[],truncated=lo==start(today-timedelta(days=2)),context_pending=False)
   elif p=='/v1/activities': data=dict(cards=[c for c in cards if q.get('q',[''])[0] in (c['title']+c['summary']+c['app'])],scanned=len(cards),next_cursor=None,journal_epoch=1)
   elif p=='/v1/overview':
    totals=[dict(category=c['id'],duration_ms=sum(x['end_ms']-x['start_ms'] for x in cards if x['category']==c['id'])) for c in cats]
    data=dict(categories=totals,apps=[dict(app='org.example.notes',duration_ms=sum(x['end_ms']-x['start_ms'] for x in cards))],topics=['花園改造','排程核對'],total_ms=sum(x['end_ms']-x['start_ms'] for x in cards))
   elif p=='/v1/briefs': data=dict(briefs=[])
   elif p=='/v1/reviews': data=dict(records=[],truncated=False)
   elif p=='/v1/replay': data=dict(images=[dict(id=f'shot{i}',app='org.example.notes',at_ms=lo+i*10000) for i in range(12)],next_cursor=None)
   elif p.startswith('/v1/replay/') and not p.endswith('/image'):
    data=dict(screenshot=dict(format='webp' if args.image.suffix=='.webp' else 'jpeg',base64=base64.b64encode(args.image.read_bytes()).decode()))
   elif p.endswith('/image'):
    body=args.image.read_bytes(); self.send_response(200); self.send_header('Content-Type',mimetypes.guess_type(args.image)[0] or 'image/jpeg');self.send_header('Cache-Control','no-store');self.end_headers();self.wfile.write(body);return
   else: data={}
   body=json.dumps(data,ensure_ascii=False).encode(); mime='application/json'
  else:
   rel='index.html' if p=='/' else p.lstrip('/'); f=ROOT/rel
   if not f.is_file() or ROOT not in f.resolve().parents: self.send_error(404);return
   body=f.read_bytes();mime=mimetypes.guess_type(f)[0] or 'application/octet-stream'
  self.send_response(code);self.send_header('Content-Type',mime);self.send_header('Cache-Control','no-store');self.end_headers();self.wfile.write(body)
ThreadingHTTPServer(('127.0.0.1',args.port),Handler).serve_forever()
