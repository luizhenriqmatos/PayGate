from playwright.sync_api import sync_playwright
import json,pathlib
with sync_playwright() as pw:
 b=pw.chromium.launch(args=['--no-sandbox'])
 p=b.new_page();errors=[];p.on('pageerror',lambda e:errors.append(str(e)))
 keys=[];mode=['HEALTHY'];lost=[]
 def route(r):
  u=r.request.url
  if u.endswith('ops.html'):return r.fulfill(path='src/main/resources/static/ops.html')
  if u.endswith('/payments'):
   keys.append(r.request.headers['idempotency-key']);d=dict(paymentId='pay_demo',status='PROCESSING',replayed=len(keys)>1)
  elif u.endswith('/operations'):d=dict(totals=dict(total=1,settled=1,rejected=0,pending=0),payments=[dict(id='pay_demo',amount=10,currency='BRL',status='SETTLED',approvals=1)],events=[dict(payment_id='pay_demo',kind='PaymentSettled',sent=True)])
  elif u.endswith('/bank'):
   if r.request.method=='PUT':mode[0]=r.request.post_data_json['mode']
   d=dict(mode=mode[0],circuitBreakerState='CLOSED')
  else:lost.append(u);d={}
  r.fulfill(json=d)
 p.route('**/*',route);p.goto('http://localhost/ops.html');p.wait_for_selector('#payments td')
 for w in [1280,360]:
  p.set_viewport_size(dict(width=w,height=800));assert p.evaluate('document.documentElement.scrollWidth<=innerWidth')
 for i in ['create','repeat','down','up','lose']:
  p.click('#'+i,timeout=3000);p.wait_for_function('!document.querySelector("#create").disabled')
  if i=='down':assert mode[0]=='DOWN'
 assert mode[0]=='HEALTHY' and keys[0]==keys[1] and lost and not errors,(keys,lost,errors)
 print('PASS Chromium desktop/mobile, five controls, replay key');b.close()
