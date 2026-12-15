const {test}=require('node:test'),assert=require('node:assert/strict'),fs=require('node:fs'),vm=require('node:vm'),path=require('node:path');
const source=fs.readFileSync(path.join(__dirname,'../src/features/financeiro/report-builder.js'),'utf8').replace(/^import .*;\r?\n/gm,'').replace(/export function /g,'function ');
class Element {
 constructor(){this.children=[];this.events={};this.value='';this.hidden=true;this.disabled=false;this.textContent='';this.classList={toggle(){},add(){},remove(){}};this.style={};this.scrollWidth=1200;this.clientWidth=600;this.scrollLeft=0;}
 append(...nodes){this.children.push(...nodes)} replaceChildren(...nodes){this.children=nodes} setAttribute(k,v){this[k]=v} addEventListener(k,fn){this.events[k]=fn}
 createTHead(){const e=new Element();this.append(e);return e} createTBody(){return this.createTHead()} insertRow(){return this.createTHead()} insertCell(){return this.createTHead()}
 scrollBy(options){this.scrollLeft=Math.max(0,Math.min(this.scrollWidth-this.clientWidth,this.scrollLeft+options.left));this.events.scroll?.()}
 click(){return this.events.click?.()} remove(){}
}
function fixture(){const nodes=new Map(),get=id=>{if(!nodes.has(id))nodes.set(id,new Element());return nodes.get(id)},calls=[],pending=[],saved=new Map();let manual=false,fail=false;const events={};
 const columns=[{key:'model',label:'Modelo',type:'text'},{key:'profit',label:'Lucro',type:'money'},{key:'buyerDocument',label:'CPF/CNPJ',type:'text'}];
 const response={columns,rows:[['<script>alert(1)</script>',17000,'00123456789']],vehicleIds:['17'],total:1,hash:'canonical'};
 get('sales-report-builder').querySelector=s=>get(s.slice(1));
 const context={state:{serverDate:'2026-12-14'},document:{addEventListener:(name,fn)=>events[name]=fn,getElementById:get,createElement:()=>new Element(),createTextNode:t=>({textContent:t}),body:new Element()},localStorage:{getItem:k=>saved.get(k),setItem:(k,v)=>saved.set(k,v)},Date,Number,Set,JSON,URL:{createObjectURL:()=> 'blob:test',revokeObjectURL(){}},setTimeout:fn=>fn(),requestAnimationFrame:fn=>fn(),fetch:async(url,options)=>{calls.push({url,body:JSON.parse(options.body)});if(manual)return new Promise(resolve=>pending.push(resolve));return fail?{ok:false,status:500}:{ok:true,status:200,json:async()=>response,blob:async()=>({})}}};
 vm.createContext(context);vm.runInContext(source+';initReportBuilder();this.api={validSelection,moveColumn,reorderColumns,formatReportValue};',context);
 return{get,calls,response,pending,navigate:tabId=>events['mcampos:tabchange']({detail:{tabId}}),api:context.api,manual:()=>manual=true,fail:()=>fail=true};
}
const tick=()=>new Promise(resolve=>setImmediate(resolve));
test('selection and ordering update the preview and the same ordered keys are exported',async()=>{const f=fixture();f.navigate('financeiro-relatorios');await tick();assert.equal(f.get('report-start').value,'2026-11-01');assert.equal(f.get('report-end').value,'2026-11-30');assert.equal(f.get('report-download').disabled,false);
 const chooser=f.get('report-columns');assert.equal(chooser.children.length,3);const second=chooser.children[1];second.children[1].events.keydown({key:'ArrowUp',preventDefault(){}});
 const table=f.get('report-table');assert.equal(table.children[0].children[0].children[0].textContent,'Lucro');assert.equal(table.children[1].children[0].children[1].textContent,'<script>alert(1)</script>');
 await f.get('report-download').click();assert.equal(f.calls[1].url,'/api/crm/reports/vehicles.xlsx');assert.deepEqual(JSON.parse(JSON.stringify(f.calls[1].body.columns)),['profit','model','buyerDocument']);assert.equal(f.calls[1].body.previewHash,'canonical');
 for(const row of chooser.children){const check=row.children[0].children[0];check.checked=false;check.events.change();}assert.equal(f.get('report-download').disabled,true);
});
test('late period responses cannot replace the latest preview and errors disable downloading',async()=>{const f=fixture();f.manual();f.navigate('financeiro-relatorios');f.get('report-start').value='2026-10-01';f.get('report-end').value='2026-10-31';f.get('report-start').events.change();assert.equal(f.pending.length,2);
 f.pending[1]({ok:true,json:async()=>({...f.response,total:2})});await tick();f.pending[0]({ok:true,json:async()=>({...f.response,total:99})});await tick();assert.match(f.get('report-count').textContent,/^2 venda/);
 f.get('report-start').value='2026-12-31';await f.get('report-start').events.change();assert.equal(f.get('report-download').disabled,true);assert.match(f.get('report-message').textContent,/período válido/);
});
test('saved preferences reject unknown keys and formatting preserves documents and missing values',()=>{const {api}=fixture();assert.deepEqual(Array.from(api.validSelection(['password','profit','profit'],[{key:'profit'}])),['profit']);assert.deepEqual(Array.from(api.moveColumn(['model','profit'],'model',-1)),['model','profit']);assert.equal(api.formatReportValue('00123456789','text'),'00123456789');assert.equal(api.formatReportValue(null,'money'),'');assert.equal(api.formatReportValue('2026-11-01','date'),'01/11/2026');});

test('leaving the report submenu ignores its late response',async()=>{
 const f=fixture();f.manual();f.navigate('financeiro-relatorios');f.navigate('financeiro');f.pending[0]({ok:true,json:async()=>f.response});await tick();assert.equal(f.get('report-count').textContent,'');assert.equal(f.get('report-download').disabled,true);
});

test('dragging a selected column updates preview, saved preference and workbook order without reloading data',async()=>{
 const f=fixture();f.navigate('financeiro-relatorios');await tick();const chooser=f.get('report-columns');let payload;
 const event={preventDefault(){},dataTransfer:{setData(type,value){payload=value}}};
 chooser.children[0].children[1].events.dragstart(event);assert.equal(payload,'model');
 chooser.children[2].events.dragover(event);chooser.children[2].events.drop(event);
 assert.equal(f.get('report-table').children[0].children[0].children[2].textContent,'Modelo');assert.equal(f.calls.length,1);
 await f.get('report-download').click();assert.deepEqual(JSON.parse(JSON.stringify(f.calls[1].body.columns)),['profit','buyerDocument','model']);
});
test('invalid drag keys cannot insert unknown report columns',()=>{const f=fixture();assert.deepEqual(Array.from(f.api.reorderColumns(['model','profit'],'foreign','profit')),['model','profit']);});
