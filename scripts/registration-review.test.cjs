const fs=require('fs'),vm=require('vm'),assert=require('node:assert/strict'),{test}=require('node:test'),path=require('path');
const source=fs.readFileSync(path.join(__dirname,'../src/features/estoque/registration-review.js'),'utf8').replace(/^import .*;\r?\n/gm,'').replaceAll('export ','');
class Node {
 constructor(tag='div'){this.tagName=tag;this.textContent='';this.children=[];this.hidden=false;this.disabled=false;this.value='';this.classes=new Set();this.classList={add:v=>this.classes.add(v),remove:v=>this.classes.delete(v)};}
 append(...nodes){this.children.push(...nodes)} replaceChildren(...nodes){this.children=nodes} focus(){this.focused=true} scrollIntoView(){this.scrolled=true}
}
const issue=(extra={})=>({code:'sale.buyerDocument',severity:'warning',module:'vendas',recordId:'sale',carId:'1',label:'Veículo <script>bad()</script>',field:'buyerDocument',message:'Documento ausente.',relatedVehicleIds:[],...extra});
function fixture(options={}) {
 const ids=['registration-review','open-registration-review','registration-review-close','registration-review-refresh','registration-review-severity','registration-review-module','registration-review-more','registration-review-continue','registration-review-cancel','registration-review-export-actions','registration-review-summary','registration-review-scope','registration-review-result','registration-review-items','registration-review-error','cd-sell-doc','edit-exp-car'];
 const nodes=Object.fromEntries(ids.map(id=>[id,new Node()]));nodes['registration-review'].hidden=true;nodes['registration-review-export-actions'].hidden=true;
 const document={getElementById:id=>nodes[id]||null,createElement:tag=>new Node(tag),querySelectorAll:()=>[]};
 const state={estoque:[{id:1}],vendas:[],despesas:[],companyCnpjs:[]},requests=[],opened=[],toasts=[];
 let report={issues:[issue()],checkedVehicles:1,checkedSales:1,checkedExpenses:0},failure=false,release;
 const gate=options.deferred?new Promise(resolve=>release=resolve):null;
 const context={document,state,Set,JSON,fetch:async(url,request)=>{requests.push({url,request});if(gate)await gate;if(failure)throw Error('Falha de conexão');return{ok:true,json:async()=>report}},window:{switchTab:tab=>{nodes['open-registration-review'].navigated=tab},showToast:m=>toasts.push(m),openCarDetails:(id,origin)=>opened.push(['car',id,origin]),switchCarDetailsTab:tab=>opened.push(['tab',tab]),openEditDespesaModal:id=>opened.push(['expense',id])}};
 vm.createContext(context);vm.runInContext(source+';this.api={bindRegistrationReview,reviewBeforeSalesExport,reviewIssuesForSelection};',context);context.api.bindRegistrationReview();
 return{nodes,state,requests,opened,toasts,api:context.api,setReport:v=>report={...report,...v},fail:v=>failure=v,release:()=>release()};
}
async function settle(){for(let i=0;i<12;i++)await Promise.resolve()}
test('review reads without writes, renders text safely and opens the correct sale field',async()=>{
 const f=fixture(),before=JSON.stringify(f.state);f.nodes['open-registration-review'].onclick();await settle();
 assert.equal(f.nodes['open-registration-review'].navigated,'estoque');assert.equal(f.requests[0].url,'/api/crm/review');assert.equal(f.requests[0].request.method,undefined);assert.equal(JSON.stringify(f.state),before);
 const row=f.nodes['registration-review-items'].children[0];assert.equal(row.children[0].children[1].textContent,'Veículo <script>bad()</script>');assert.equal(row.children[0].innerHTML,undefined);
 await row.children[1].children[0].onclick();assert.deepEqual(f.opened,[['car','1','estoque'],['tab','docs']]);assert.ok(f.nodes['cd-sell-doc'].classes.has('review-field-highlight'));assert.ok(f.nodes['cd-sell-doc'].focused);
});
test('export reviews only selected vehicles and needs an explicit decision when issues exist',async()=>{
 const f=fixture();let completed=false;const pending=f.api.reviewBeforeSalesExport(['1']).then(value=>{completed=true;return value});await settle();assert.equal(completed,false);assert.equal(f.nodes['registration-review-export-actions'].hidden,false);
 f.nodes['registration-review-cancel'].onclick();assert.equal(await pending,false);
 const accepted=f.api.reviewBeforeSalesExport(['1']);await settle();f.nodes['registration-review-continue'].onclick();assert.equal(await accepted,true);
 assert.equal(await f.api.reviewBeforeSalesExport(['other']),true);assert.equal(f.nodes['registration-review'].hidden,true);
});
test('filters and pagination do not hide the full issue count',async()=>{
 const f=fixture();f.setReport({issues:Array.from({length:55},(_,i)=>issue({severity:i===0?'error':'warning',module:i===0?'despesas':'vendas'}))});f.nodes['open-registration-review'].onclick();await settle();
 assert.equal(f.nodes['registration-review-items'].children.length,50);assert.equal(f.nodes['registration-review-more'].hidden,false);f.nodes['registration-review-more'].onclick();assert.equal(f.nodes['registration-review-items'].children.length,55);
 f.nodes['registration-review-severity'].value='error';f.nodes['registration-review-severity'].onchange();assert.equal(f.nodes['registration-review-items'].children.length,1);assert.match(f.nodes['registration-review-summary'].textContent,/55 ocorrência/);
});
test('network failure cannot silently export and a retry can recover',async()=>{
 const f=fixture();f.fail(true);assert.equal(await f.api.reviewBeforeSalesExport(['1']),false);assert.equal(f.nodes['registration-review-continue'].disabled,true);assert.match(f.nodes['registration-review-error'].textContent,/conexão/);
 f.fail(false);f.setReport({issues:[]});assert.equal(await f.api.reviewBeforeSalesExport(['1']),true);
});
test('filter changes cannot resurrect a healthy old report after a failed refresh',async()=>{
 const f=fixture();f.setReport({issues:[]});f.nodes['open-registration-review'].onclick();await settle();assert.match(f.nodes['registration-review-summary'].textContent,/Nenhuma inconsistência/);
 f.fail(true);await f.nodes['registration-review-refresh'].onclick();await settle();f.nodes['registration-review-severity'].value='warning';f.nodes['registration-review-severity'].onchange();
 assert.equal(f.nodes['registration-review-summary'].textContent,'Conferência não concluída.');assert.equal(f.nodes['registration-review-continue'].disabled,true);assert.equal(f.nodes['registration-review-items'].children.length,0);
});
test('closing while a read is pending prevents a late response reopening the review',async()=>{
 const f=fixture({deferred:true});const pending=f.api.reviewBeforeSalesExport(['1']);await settle();f.nodes['registration-review-close'].onclick();f.release();assert.equal(await pending,false);assert.equal(f.nodes['registration-review'].hidden,true);
});
test('changes refresh an open review and remove resolved warnings without modifying data',async()=>{
 const f=fixture();f.nodes['open-registration-review'].onclick();await settle();f.state.vendas=[{id:'sale',clientDocument:'saved'}];f.setReport({issues:[]});const before=JSON.stringify(f.state);f.api.bindRegistrationReview();await settle();
 assert.equal(f.requests.length,2);assert.match(f.nodes['registration-review-summary'].textContent,/Nenhuma inconsistência/);assert.equal(JSON.stringify(f.state),before);
});
test('orphan expenses still open their own editor and duplicate records open the related vehicle',async()=>{
 const f=fixture();f.setReport({issues:[issue({module:'despesas',carId:'missing',field:'vehicle'}),issue({module:'estoque',relatedVehicleIds:['1']})]});f.nodes['open-registration-review'].onclick();await settle();
 await f.nodes['registration-review-items'].children[0].children[1].children[0].onclick();assert.deepEqual(f.opened,[['expense','sale']]);
 await f.nodes['registration-review-items'].children[1].children[1].children[1].onclick();assert.deepEqual(f.opened.slice(1),[['car','1','estoque'],['tab','geral']]);
});
