import { state } from '../../services/state.js';

const preferenceKey = 'mcampos-report-columns-v1';
const accountant = ['model', 'plate', 'saleDate', 'purchase', 'expenses', 'salePrice', 'profit', 'buyer', 'buyerDocument', 'seller', 'sellerDocument'];
export function validSelection(saved, columns) {
    const keys = new Set(columns.map(c => c.key));
    const selection = Array.isArray(saved) ? [...new Set(saved.filter(k => keys.has(k)))] : [];
    return selection.length ? selection : accountant.filter(k => keys.has(k));
}
export function moveColumn(selection, key, offset) {
    const next = [...selection], from = next.indexOf(key), to = from + offset;
    if (from >= 0 && to >= 0 && to < next.length) [next[from], next[to]] = [next[to], next[from]];
    return next;
}
export function formatReportValue(value, type) {
    if (value === null || value === undefined || value === '') return '';
    if (type === 'date') {
        const iso = Array.isArray(value) ? value.map((n, i) => i ? String(n).padStart(2, '0') : n).join('-') : String(value);
        return /^\d{4}-\d{2}-\d{2}$/.test(iso) ? iso.split('-').reverse().join('/') : iso;
    }
    if (type === 'money') return Number(value).toLocaleString('pt-BR', { minimumFractionDigits: 2, maximumFractionDigits: 2 });
    if (type === 'percent') return (Number(value) * 100).toLocaleString('pt-BR', { maximumFractionDigits: 2 }) + '%';
    return String(value);
}

export function initReportBuilder() {
    const panel = document.getElementById('sales-report-builder');
    if (!panel) return;
    const el = id => panel.querySelector('#report-' + id);
    const viewport = el('viewport'), scrollbar = el('scrollbar');
    function updateScroll() {
        const max = Math.max(0, viewport.scrollWidth - viewport.clientWidth);
        el('scroll-track').style.width = viewport.scrollWidth + 'px';
        el('scroll-tools').hidden = max <= 1;
        if (Math.abs(scrollbar.scrollLeft - viewport.scrollLeft) > 1) scrollbar.scrollLeft = viewport.scrollLeft;
        el('scroll-left').disabled = viewport.scrollLeft <= 1;
        el('scroll-right').disabled = viewport.scrollLeft >= max - 1;
    }
    viewport.addEventListener('scroll', updateScroll);
    scrollbar.addEventListener('scroll', () => {
        if (Math.abs(viewport.scrollLeft - scrollbar.scrollLeft) > 1) viewport.scrollLeft = scrollbar.scrollLeft;
        updateScroll();
    });
    el('scroll-left').addEventListener('click', () => viewport.scrollBy({ left: -Math.max(160, viewport.clientWidth * .8), behavior: 'smooth' }));
    el('scroll-right').addEventListener('click', () => viewport.scrollBy({ left: Math.max(160, viewport.clientWidth * .8), behavior: 'smooth' }));
    if (typeof ResizeObserver !== 'undefined') new ResizeObserver(updateScroll).observe(viewport);
    let data = null, selected = [], version = 0, exporting = false;
    const period = () => ({ mode: 'sale', start: el('start').value, end: el('end').value });
    const message = (text, error = false) => { el('message').textContent = text; el('message').classList.toggle('report-error', error); };
    function savePreference() { try { localStorage.setItem(preferenceKey, JSON.stringify(selected)); } catch { /* Selection still works when browser storage is unavailable. */ } }
    function button(label, title, handler, disabled = false) {
        const b = document.createElement('button'); b.type = 'button'; b.textContent = label; b.title = title; b.setAttribute('aria-label', title); b.disabled = disabled; b.addEventListener('click', handler); return b;
    }
    function render() {
        const columns = data?.columns || [], chooser = el('columns'); chooser.replaceChildren();
        const order = data ? [...selected, ...columns.map(c => c.key).filter(k => !selected.includes(k))] : [];
        for (const key of order) {
            const column = columns.find(c => c.key === key), row = document.createElement('div'), label = document.createElement('label'), check = document.createElement('input');
            row.className = 'report-column'; check.type = 'checkbox'; check.checked = selected.includes(key);
            check.addEventListener('change', () => { selected = check.checked ? [...selected, key] : selected.filter(k => k !== key); savePreference(); render(); });
            label.append(check, document.createTextNode(column.label)); row.append(label);
            if (check.checked) {
                const index = selected.indexOf(key);
                row.append(button('↑', 'Mover ' + column.label + ' para a esquerda', () => { selected = moveColumn(selected, key, -1); savePreference(); render(); }, index === 0));
                row.append(button('↓', 'Mover ' + column.label + ' para a direita', () => { selected = moveColumn(selected, key, 1); savePreference(); render(); }, index === selected.length - 1));
            }
            chooser.append(row);
        }
        const table = el('table'); table.replaceChildren();
        if (data && selected.length) {
            const head = table.createTHead().insertRow();
            const indices = selected.map(k => columns.findIndex(c => c.key === k));
            indices.forEach(i => { const th = document.createElement('th'); th.scope = 'col'; th.textContent = columns[i].label; head.append(th); });
            const body = table.createTBody();
            data.rows.forEach(values => { const tr = body.insertRow(); indices.forEach(i => { tr.insertCell().textContent = formatReportValue(values[i], columns[i].type); }); });
        }
        el('count').textContent = data ? `${data.total} venda(s) no período · ${selected.length} coluna(s)` + (data.total > data.rows.length ? ` · Prévia das primeiras ${data.rows.length}; o Excel incluirá todas.` : '') : '';
        el('download').disabled = exporting || !data?.total || !selected.length;
        el('preset').disabled = !data || exporting;
        requestAnimationFrame(updateScroll);
        if (data && !selected.length) message('Selecione pelo menos uma coluna.');
    }
    async function refresh() {
        const current = ++version;
        data = null; render();
        const range = period();
        if (!range.start || !range.end || range.start > range.end) { message('Informe um período válido, com início anterior ou igual ao fim.', true); return; }
        message('Carregando as vendas…'); panel.setAttribute('aria-busy', 'true');
        try {
            const response = await fetch('/api/crm/reports/vehicles/preview', { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ kind: 'sales', period: range }) });
            if (!response.ok) throw new Error('Não foi possível carregar a prévia. Tente atualizar novamente.');
            const result = await response.json(); if (current !== version) return;
            data = result;
            if (!selected.length) { let saved; try { saved = JSON.parse(localStorage.getItem(preferenceKey)); } catch { /* Use the accountant preset. */ } selected = validSelection(saved, data.columns); }
            message(data.total ? 'Escolha as colunas e a ordem. Campos vazios indicam informações não cadastradas. O lucro desconta compra e despesas vinculadas ao veículo.' : 'Nenhuma venda com data válida neste período. Confira as datas nas fichas.');
            render();
        } catch (error) { if (current === version && error.name !== 'AbortError') message(error.message, true); }
        finally { if (current === version) panel.setAttribute('aria-busy', 'false'); }
    }
    el('preset').addEventListener('click', () => { selected = validSelection(accountant, data.columns); savePreference(); message('Modelo para envio à contadora selecionado.'); render(); });
    el('refresh').addEventListener('click', refresh);
    el('start').addEventListener('change', refresh); el('end').addEventListener('change', refresh);
    el('download').addEventListener('click', async () => {
        if (exporting || !data?.total || !selected.length) return;
        const snapshot = data, range = period(), keys = [...selected]; exporting = true; render();
        try {
            const response = await fetch('/api/crm/reports/vehicles.xlsx', { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ kind: 'sales', vehicleIds: snapshot.vehicleIds, period: range, query: '', status: 'vendido', columns: keys, previewHash: snapshot.hash }) });
            if (response.status === 409 || response.status === 400) { data = null; throw new Error('Os dados mudaram. Clique em Atualizar prévia para conferir antes de baixar.'); }
            if (!response.ok) throw new Error('Não foi possível baixar o Excel. Tente novamente.');
            const url = URL.createObjectURL(await response.blob()), link = document.createElement('a');
            link.href = url; link.download = `mcampos-contadora-${range.start}-${range.end}.xlsx`; document.body.append(link); link.click(); link.remove(); setTimeout(() => URL.revokeObjectURL(url), 10000);
            message('Excel gerado com as colunas selecionadas, sem formatação visual personalizada.');
        } catch (error) { data = null; message(error.message, true); }
        finally { exporting = false; render(); }
    });
    document.addEventListener('mcampos:tabchange', event => {
        if (event.detail.tabId !== 'financeiro-relatorios') { version++; panel.setAttribute('aria-busy', 'false'); return; }
        if (!el('start').value) {
            const today = state.serverDate || new Date().toISOString().slice(0, 10), date = new Date(today + 'T12:00:00Z');
            const previous = new Date(Date.UTC(date.getUTCFullYear(), date.getUTCMonth(), 0));
            el('start').value = previous.toISOString().slice(0, 8) + '01'; el('end').value = previous.toISOString().slice(0, 10);
        }
        refresh();
    });
}
