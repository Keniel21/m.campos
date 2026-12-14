const modules = { estoque:'Veículos', vendas:'Vendas', despesas:'Despesas', clientes:'Clientes / Lojas', documentos:'Documentos', company_cnpjs:'Empresas vendedoras', pendencias:'Opções de pendência', status_mc_options:'Opções de Status MC', status_options:'Opções de Status', purchase_store_options:'Lojas de compra',finance_settings:'Início do controle financeiro',finance_accounts:'Contas financeiras',finance_titles:'Contas a pagar / receber',finance_settlements:'Baixas e estornos' };
const actions = { create:'Cadastro criado', update:'Alteração', delete:'Registro excluído', trash:'Movido para a lixeira', restore:'Restaurado da lixeira',cancel:'Conta cancelada',reverse:'Baixa estornada' };
const fields = { model:'Modelo',brand:'Marca',year:'Ano',km:'Quilometragem',color:'Cor',plate:'Placa',chassis:'Chassi',renavam:'Renavam',buyPrice:'Valor de compra',sellPrice:'Valor de venda',purchaseDate:'Data de entrada',soldDate:'Data da venda',saleDate:'Data da venda',status:'Situação',documentStatus:'Pendência',statusMc:'Status MC',customStatus:'Status',purchaseStore:'Loja de compra',type:'Tipo',channel:'Canal',notes:'Anotações',obs:'Observações',desc:'Descrição',description:'Descrição',val:'Valor',date:'Data',category:'Categoria',client:'Comprador',clientDocument:'CPF/CNPJ do comprador',sellerCnpj:'CNPJ da empresa vendedora',profit:'Lucro após despesas',margin:'Margem',name:'Nome',cnpj:'CNPJ',cpf:'CPF',document:'CPF/CNPJ',phone:'Telefone',email:'E-mail',address:'Endereço',city:'Cidade',state:'Estado',zip:'CEP',number:'Número',neighborhood:'Bairro',complement:'Complemento',fileName:'Nome do arquivo',fileType:'Tipo de arquivo',storageHash:'Identificação do arquivo',storageSize:'Tamanho do arquivo',storageMediaType:'Formato do arquivo',trashedAt:'Data de exclusão',code:'Código da opção',legacyValue:'Valor anterior à migração',vehicleLink:'Vínculo com veículo',photoFingerprint:'Fotos (identificação)',title:'Título',time:'Horário' };
const aliases={client_document:'clientDocument',seller_cnpj:'sellerCnpj',document_status:'documentStatus',purchase_date:'purchaseDate',buy_price:'buyPrice',sell_price:'sellPrice',file_name:'fileName',file_type:'fileType',carId:'vehicleLink',car_id:'vehicleLink',interestCarId:'vehicleLink'};
Object.assign(fields,{start_date:'Início do controle',opening_balance:'Saldo inicial',active:'Ativa',amount:'Valor',direction:'Pagar / receber',counterparty:'Pagador / favorecido',due_date:'Vencimento',installment_number:'Parcela',installment_count:'Quantidade de parcelas',source_module:'Tipo de origem',source_id:'Registro de origem',vehicle_id:'Vínculo com veículo',title_id:'Conta a pagar / receber',account_id:'Conta financeira',paid_on:'Data da baixa',method:'Forma de pagamento',note:'Observação',cancelled_at:'Cancelamento registrado em',cancellation_reason:'Motivo do cancelamento',reversed_at:'Estorno registrado em',reversal_on:'Data do estorno',reversal_reason:'Motivo do estorno'});
let panel, items, message, more, moduleInput, start, end, scope, next=null, vehicle=null, generation=0;
function node(tag,text,className) {const el=document.createElement(tag);if(text!==undefined)el.textContent=text;if(className)el.className=className;return el;}
function value(v) {return v===null||v===undefined||v===''?'Não informado':String(v);}
export function historyChanges(changes) {
    return Object.entries(changes).filter(([key])=>!aliases[key] || !changes[aliases[key]]).map(([key,change])=>({field:fields[aliases[key]||key]||key,before:value(change.before),after:value(change.after)}));
}
function row(item) {
    const article=node('article',undefined,'change-history-item');
    const time=new Date(item.occurredAt).toLocaleString('pt-BR',{timeZone:'America/Sao_Paulo'});
    article.append(node('strong',`${actions[item.action]||item.action} · ${modules[item.module]||item.module}`),node('p',`${item.label} · #${item.recordId}`),node('small',`${time} · ${item.actor}`));
    const detail=node('details');detail.append(node('summary','Ver o que mudou'));
    const list=node('dl');for(const change of historyChanges(item.changes)) {
        list.append(node('dt',change.field),node('dd',`${change.before} → ${change.after}`));
    }
    detail.append(list);article.append(detail);return article;
}
async function load(append=false) {
    const request=++generation;more.disabled=true;
    if(!append){items.replaceChildren();next=null;more.hidden=true;}
    message.textContent='Carregando histórico…';
    const params=new URLSearchParams();
    if(moduleInput.value)params.set('module',moduleInput.value);
    if(vehicle!==null)params.set('vehicleId',vehicle);
    if(start.value)params.set('start',start.value);if(end.value)params.set('end',end.value);
    if(append&&next)params.set('before',next);
    try {
        const response=await fetch(`/api/crm/history?${params}`,{cache:'no-store'});
        if(!response.ok)throw new Error(response.status===400?'Confira as datas do período.':'Não foi possível carregar o histórico. Tente atualizar.');
        const report=await response.json();if(request!==generation||panel.hidden)return;
        for(const item of report.items)items.append(row(item));
        next=report.next;more.hidden=!next;message.textContent=items.children.length?'Alterações mais recentes primeiro. Horários de Brasília.':'Nenhuma alteração neste filtro. O histórico começou nesta entrega; alterações antigas não foram reconstruídas.';
    } catch(error) {if(request!==generation||panel.hidden)return;message.textContent=error.message;more.hidden=true;}
    finally {if(request===generation)more.disabled=false;}
}
export function openChangeHistory(host,carId=null) {
    if(!panel)return;vehicle=carId===null?null:String(carId);generation++;moduleInput.value='';start.value='';end.value='';
    scope.textContent=vehicle===null?'Todos os cadastros':'Veículo #'+vehicle+' e seus vínculos (inclusive excluídos)';
    host.prepend(panel);panel.hidden=false;load();panel.scrollIntoView({behavior:'smooth',block:'start'});
}
export function initChangeHistory() {
    if(panel)return;
    panel=node('section',undefined,'change-history');panel.hidden=true;panel.id='change-history';panel.setAttribute('aria-label','Histórico de alterações');
    const heading=node('div',undefined,'change-history-heading'),title=node('h3','Histórico de alterações'),close=node('button','Fechar','btn btn-secondary');close.type='button';close.onclick=()=>{generation++;panel.hidden=true;items.replaceChildren();};heading.append(title,close);
    scope=node('p');const note=node('small','Consulta de alterações salvas. Não desfaz operações nem registra acessos ou o conteúdo de arquivos.');
    const filters=node('form',undefined,'change-history-filters');moduleInput=node('select');moduleInput.append(node('option','Todos os cadastros'));moduleInput.children[0].value='';
    for(const [key,label] of Object.entries(modules)){const option=node('option',label);option.value=key;moduleInput.append(option);}
    start=node('input');start.type='date';end=node('input');end.type='date';
    for(const [name,input] of [['Cadastro',moduleInput],['De',start],['Até',end]]) {const label=node('label',name);input.className='form-control';label.append(input);filters.append(label);}
    for(const input of [moduleInput,start,end]) input.onchange=()=>load();
    const refresh=node('button','Atualizar','btn btn-secondary');refresh.type='submit';filters.append(refresh);filters.onsubmit=e=>{e.preventDefault();load();};
    message=node('p');message.setAttribute('role','status');items=node('div',undefined,'change-history-items');more=node('button','Carregar mais','btn btn-secondary');more.type='button';more.hidden=true;more.onclick=()=>load(true);
    panel.append(heading,scope,note,filters,message,items,more);
    for(const id of ['estoque-tab','clientes-tab','financeiro-tab']){
        const host=document.getElementById(id);if(!host)continue;
        const button=node('button','Histórico de alterações','btn btn-secondary change-history-open');button.type='button';button.onclick=()=>openChangeHistory(host);
        const controls=host.querySelector('.table-controls');if(controls)controls.append(button);else host.prepend(button);
    }
    const details=document.getElementById('car-details-tab'),bar=details?.querySelector('.car-details-header-bar-premium');
    if(bar){const button=node('button','Histórico','btn btn-secondary');button.type='button';button.onclick=()=>{if(window.currentCdCarId!==null&&window.currentCdCarId!==undefined)openChangeHistory(details,window.currentCdCarId);};bar.append(button);}
}
