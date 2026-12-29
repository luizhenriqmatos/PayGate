import {readFileSync} from 'node:fs';
import {runInNewContext} from 'node:vm';
import assert from 'node:assert/strict';
import {webcrypto} from 'node:crypto';
const html=readFileSync(new URL('../src/main/resources/static/ops.html',import.meta.url),'utf8');
const elements={},buttons=[];
for(const [,id] of html.matchAll(/id="(\w+)"/g)){
 elements[id]={id,value:'10',reportValidity:()=>true,replaceChildren(){},insertRow:()=>({insertCell:()=>({})})};
 if(html.includes('<button id="'+id+'"'))buttons.push(elements[id]);
}
let mode='HEALTHY',lost=false;
const calls=[];
async function fetch(url,o){
 let data;
 if(url.endsWith('/payments')){
  calls.push(o);data={paymentId:'pay_1',status:'PROCESSING',replayed:calls.length>1};
 }else if(url.endsWith('/bank')){
  if(o.method==='PUT')mode=JSON.parse(o.body).mode;
  data={mode,circuitBreakerState:'CLOSED'};
 }else if(url.endsWith('/operations')){
  data={totals:{total:1},payments:[{amount:10,currency:'BRL',status:'SETTLED'}],events:[{sent:true}]};
 }else if(url.endsWith('/lost-reply')){lost=true}
 return {ok:true,text:async()=>JSON.stringify(data)||''};
}
runInNewContext(html.split('<script>')[1].split('</script>')[0],{
 document:{getElementById:id=>elements[id],querySelectorAll:()=>buttons},fetch,crypto:webcrypto,AbortSignal,setTimeout:()=>{}
});
await elements.create.onclick();
elements.amount.value='99';
await elements.repeat.onclick();
assert.equal(calls.length,2);
assert.equal(calls[0].body,calls[1].body);
assert.equal(calls[0].headers['Idempotency-Key'],calls[1].headers['Idempotency-Key']);
await elements.down.onclick();assert.equal(mode,'DOWN');
await elements.up.onclick();assert.equal(mode,'HEALTHY');
await elements.lose.onclick();assert.ok(lost);
await new Promise(resolve=>setImmediate(resolve));
assert.equal(elements.total.textContent,1);
assert.match(elements.signal.textContent,/Atualizado/);
console.log('PASS · replay, controls, polling and rendering with stub API');
