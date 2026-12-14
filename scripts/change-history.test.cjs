const fs=require('node:fs'),vm=require('node:vm'),assert=require('node:assert/strict'),{test}=require('node:test'),path=require('node:path');
const source=fs.readFileSync(path.join(__dirname,'../src/features/change-history.js'),'utf8').replaceAll('export ','');
class Node {
 constructor(tag='div',text=''){this.tagName=tag;this.textContent=text;this.children=[];this.hidden=false;this.disabled=false;this.value='';this.parentNode=null;}
 append(...nodes){for(const n of nodes){n.parentNode=this;this.children.push(n)}}
 prepend(n){if(n.parentNode)n.parentNode.children=n.parentNode.children.filter(c=>c!==n);n.parentNode=this;this.children.unshift(n)}
 replaceChildren(...nodes){this.children=[];this.append(...nodes)} setAttribute(){} scrollIntoView(){}
 querySelector(){return null}
}
function fixture(){
 const hosts=Object.fromEntries(['estoque-tab','clientes-tab','financeiro-tab','car-details-tab','estoque-historico-tab'].map(id=>[id,new Node()]));
 const events={};let report={items:[],next:null},failure=false,gate=null;const requests=[];
 const context={document:{addEventListener:(name,fn)=>events[name]=fn,createElement:tag=>new Node(tag),getElementById:id=>hosts[id]},window:{currentCdCarId:1},URLSearchParams,Date,fetch:async(url)=>{requests.push(url);if(gate)await gate;return{ok:!failure,status:failure?500:200,json:async()=>report}}};
 vm.createContext(context);vm.runInContext(source+';this.api={initChangeHistory,openChangeHistory,historyChanges};',context);context.api.initChangeHistory();
 return{hosts,navigate:(tabId,vehicleId)=>events['mcampos:tabchange']({detail:{tabId,vehicleId}}),api:context.api,requests,setReport:r=>report=r,fail:v=>failure=v,defer:()=>{let release;gate=new Promise(resolve=>release=resolve);return release}};
}
const settle=async()=>{for(let i=0;i<15;i++)await Promise.resolve()};
test('history is lazy, scoped and renders untrusted values as text',async()=>{
 const f=fixture();assert.equal(f.requests.length,0);f.setReport({items:[{id:'1',occurredAt:'2026-12-13T20:00:00Z',actor:'<script>actor</script>',module:'estoque',recordId:'17',label:'<img onerror=bad()>',action:'update',changes:{model:{before:'Antigo',after:'Novo'}}}],next:null});
 f.api.openChangeHistory(f.hosts['estoque-tab'],17);await settle();assert.match(f.requests[0],/vehicleId=17/);
 const panel=f.hosts['estoque-tab'].children[0],row=panel.children[5].children[0];assert.match(row.children[1].textContent,/<img/);assert.match(row.children[2].textContent,/<script>/);assert.equal(row.innerHTML,undefined);
});
test('closing ignores late responses and does not reopen panel',async()=>{
 const f=fixture(),release=f.defer();f.api.openChangeHistory(f.hosts['estoque-tab']);const panel=f.hosts['estoque-tab'].children[0];panel.children[0].children[1].onclick();release();await settle();assert.equal(panel.hidden,true);assert.equal(panel.children[5].children.length,0);
});
test('pagination uses cursor, failures show retry state and filters clear old results',async()=>{
 const f=fixture();f.setReport({items:[],next:'51'});f.api.openChangeHistory(f.hosts['financeiro-tab']);await settle();const panel=f.hosts['financeiro-tab'].children[0],more=panel.children[6];assert.equal(more.hidden,false);
 await more.onclick();assert.match(f.requests[1],/before=51/);f.fail(true);await panel.children[3].onsubmit({preventDefault(){}});await settle();assert.equal(panel.children[5].children.length,0);assert.match(panel.children[4].textContent,/Não foi possível/);assert.equal(more.hidden,true);
});
test('canonical aliases are not duplicated and zero is retained',()=>{
 const f=fixture();const rows=f.api.historyChanges({buy_price:{before:1,after:0},buyPrice:{before:1,after:0},clientDocument:{before:null,after:'00123'}});assert.equal(rows.length,2);assert.equal(rows[0].after,'0');assert.equal(rows[1].after,'00123');
});
test('changing a filter resets pagination instead of mixing records from different filters',async()=>{
 const f=fixture();f.setReport({items:[],next:'51'});f.api.openChangeHistory(f.hosts['estoque-tab']);await settle();
 const panel=f.hosts['estoque-tab'].children[0],select=panel.children[3].children[0].children[0];select.value='vendas';await select.onchange();await settle();
 assert.match(f.requests[1],/module=vendas/);assert.ok(!f.requests[1].includes('before='));assert.equal(panel.children[5].children.length,0);
});

test('history opens only in its stock submenu, resets scope on direct visits and hides on leaving',async()=>{
 const f=fixture();for(const id of ['estoque-tab','financeiro-tab','clientes-tab'])assert.equal(f.hosts[id].children.length,0);
 f.navigate('financeiro');assert.equal(f.requests.length,0);f.navigate('estoque-historico','17');await settle();assert.match(f.requests[0],/vehicleId=17/);
 const panel=f.hosts['estoque-historico-tab'].children[0];assert.equal(panel.hidden,false);
 f.navigate('estoque');assert.equal(panel.hidden,true);f.navigate('estoque-historico');await settle();assert.ok(!f.requests[1].includes('vehicleId='));
});
