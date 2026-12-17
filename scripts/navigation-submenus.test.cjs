const {test}=require('node:test'),assert=require('node:assert/strict'),fs=require('node:fs'),vm=require('node:vm'),path=require('node:path');
const source=fs.readFileSync(path.join(__dirname,'../src/features/configuracoes/configuracoes.js'),'utf8');
const block=source.slice(source.indexOf('export function switchTab('),source.indexOf('// Universal menu search')).replace('export ','');
function node(id){const classes=new Set();return{id,dataset:{tab:id},attributes:{},classList:{add:k=>classes.add(k),remove:k=>classes.delete(k),toggle:(k,yes)=>yes?classes.add(k):classes.delete(k),contains:k=>classes.has(k)},setAttribute(k,v){this.attributes[k]=v},removeAttribute(k){delete this.attributes[k]}}}
function fixture(){const ids=['estoque','clientes','financeiro','estoque-historico','financeiro-relatorios','car-details'];const panes=Object.fromEntries(ids.map(id=>[id+'-tab',node(id)]));const links=Object.fromEntries(ids.map(id=>[id,node(id)]));const menus=Object.fromEntries(ids.filter(id=>id!=='car-details').map(id=>{const menu=node(id);menu.submenu={hidden:true};menu.toggle=node(id+'-toggle');menu.querySelector=selector=>selector==='a'?links[id]:['estoque','financeiro'].includes(id)?selector==='[data-submenu-toggle]'?menu.toggle:menu.submenu:null;return[id,menu]}));const heading=node('heading'),subtitle=node('subtitle'),events=[],calls=[];
 const context={closeMenuSearch(){},document:{getElementById:id=>panes[id]||(id==='current-tab-title'?heading:subtitle),querySelectorAll:selector=>selector==='.tab-pane'?Object.values(panes):selector==='.sidebar-menu .menu-item'?Object.values(menus):selector==='.sidebar-menu > .menu-item'?['estoque','clientes','financeiro'].map(id=>menus[id]):Object.values(links),querySelector:selector=>menus[selector.match(/data-tab="([^"]+)"/)?.[1]],dispatchEvent:event=>events.push(event)},window:{renderEstoque:()=>calls.push('stock'),updatePeriodUI:()=>calls.push('period'),initFinanceChart:()=>calls.push('chart')},lucide:{createIcons(){}},CustomEvent:class{constructor(name,options){this.type=name;this.detail=options.detail}},setTimeout:fn=>fn()};vm.createContext(context);vm.runInContext(source.slice(source.indexOf('// Explicit compact/expanded navigation'),source.indexOf('// Main Tab Navigation')).replaceAll('export ','')+block+';this.navigate=switchTab;this.disclose=toggleSidebarGroup;',context);return{...context,panes,menus,links,heading,events,calls};}
test('submenus have independent panes, preserve parent context and carry scoped history navigation',()=>{const f=fixture();
 f.navigate('financeiro-relatorios');assert.equal(f.panes['financeiro-relatorios-tab'].classList.contains('active'),true);assert.equal(f.panes['financeiro-tab'].classList.contains('active'),false);assert.equal(f.menus.financeiro.classList.contains('has-active-child'),true);assert.equal(f.menus.financeiro.toggle.attributes['aria-expanded'],'true');assert.equal(f.links['financeiro-relatorios'].attributes['aria-current'],'page');assert.equal(f.calls.length,0);
 f.navigate('estoque-historico',{vehicleId:'17'});assert.equal(f.panes['financeiro-relatorios-tab'].classList.contains('active'),false);assert.equal(f.menus.financeiro.classList.contains('has-active-child'),false);assert.equal(f.menus.financeiro.toggle.attributes['aria-expanded'],'true');assert.equal(f.events.at(-1).detail.vehicleId,'17');assert.equal(f.heading.innerText,'Histórico de alterações');
 f.navigate('estoque');assert.equal(f.panes['estoque-tab'].classList.contains('active'),true);assert.equal(f.links.estoque.attributes['aria-current'],'page');assert.equal(f.calls.at(-1),'stock');assert.equal(Object.values(f.panes).filter(p=>p.classList.contains('active')).length,1);
});
function sidebarFixture({saved='true',mobile=false,blocked=false}={}) {
 const classes=new Set(),attributes={},store=new Map([['sidebar-collapsed',saved]]);
 const sidebar={classList:{contains:k=>classes.has(k),remove:k=>classes.delete(k),toggle(k,force){const yes=force===undefined?!classes.has(k):force;yes?classes.add(k):classes.delete(k);return yes;}}};
 const button={setAttribute:(k,v)=>attributes[k]=v};
 const context={document:{querySelectorAll:()=>[],querySelector:()=>sidebar,getElementById:()=>button},window:{matchMedia:()=>({matches:mobile})},localStorage:{getItem:k=>{if(blocked)throw Error('Unavailable');return store.get(k)},setItem:(k,v)=>{if(blocked)throw Error('Unavailable');store.set(k,v)}},lucide:{createIcons(){}}};
 vm.createContext(context);const controller=source.slice(source.indexOf('// Explicit compact/expanded navigation'),source.indexOf('// Main Tab Navigation')).replaceAll('export ','');
 vm.runInContext(controller+';this.init=initSidebar;this.toggle=toggleSidebar;',context);return{...context,classes,attributes,button,store};
}
test('sidebar restores compact preference and explicit toggle keeps accessible label and preference in sync',()=>{
 const f=sidebarFixture();f.init();assert.ok(f.classes.has('collapsed'));assert.equal(f.attributes['aria-expanded'],'false');assert.equal(f.attributes['aria-label'],'Expandir menu');
 f.toggle();assert.ok(!f.classes.has('collapsed'));assert.equal(f.attributes['aria-expanded'],'true');assert.equal(f.store.get('sidebar-collapsed'),'false');assert.match(f.button.innerHTML,/Recolher menu/);
 f.toggle();assert.equal(f.store.get('sidebar-collapsed'),'true');assert.equal(f.attributes['aria-label'],'Expandir menu');
});
test('mobile starts with closed drawer and navigation works when preference storage is unavailable',()=>{
 const mobile=sidebarFixture({saved:'false',mobile:true});mobile.init();assert.ok(mobile.classes.has('collapsed'));mobile.toggle();assert.ok(!mobile.classes.has('collapsed'));
 const blocked=sidebarFixture({blocked:true});assert.doesNotThrow(()=>{blocked.init();blocked.toggle()});assert.equal(blocked.attributes['aria-expanded'],'false');
});

test('disclosure toggles never navigate or reload data, including when the selected child is hidden',()=>{
 const f=fixture();f.navigate('financeiro-relatorios');const count=f.events.length;
 f.disclose('financeiro');assert.equal(f.menus.financeiro.submenu.hidden,true);assert.equal(f.menus.financeiro.toggle.attributes['aria-expanded'],'false');assert.equal(f.events.length,count);assert.equal(f.panes['financeiro-relatorios-tab'].classList.contains('active'),true);
 f.disclose('estoque');assert.equal(f.menus.estoque.submenu.hidden,false);assert.equal(f.menus.financeiro.submenu.hidden,true);assert.equal(f.events.length,count);
 f.navigate('financeiro');assert.equal(f.menus.financeiro.submenu.hidden,true);assert.equal(f.menus.estoque.submenu.hidden,false);
 f.disclose('financeiro');assert.equal(f.menus.financeiro.submenu.hidden,false);f.disclose('financeiro');assert.equal(f.menus.financeiro.submenu.hidden,true);
});
