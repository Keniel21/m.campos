import { state } from '../../services/state.js';

export function reviewIssuesForSelection(report, ids = null) {
    const selected = ids === null ? null : new Set(ids.map(String));
    return (report?.issues || []).filter(issue => selected === null || selected.has(String(issue.carId)));
}

let binding;
function fingerprint() {
    return JSON.stringify([state.estoque, state.vendas, state.despesas, state.companyCnpjs]);
}
function element(tag, text, className) {
    const node = document.createElement(tag);
    if (text !== undefined) node.textContent = text;
    if (className) node.className = className;
    return node;
}
function finish(allow) {
    if (!binding?.pending) return;
    const resolve = binding.pending; binding.pending = null;
    document.getElementById('registration-review-export-actions').hidden = true;
    resolve(allow);
}
function closeReview() {
    finish(false);
    binding.request++;
    binding.panel.hidden = true;
    document.getElementById('open-registration-review').focus();
}
async function openIssue(issue, relatedId = null) {
    finish(false);
    document.querySelectorAll('.review-field-highlight').forEach(node => node.classList.remove('review-field-highlight'));
    if (issue.module === 'despesas' && !relatedId) {
        window.openEditDespesaModal?.(issue.recordId);
    } else if (relatedId || issue.carId) {
        const id = relatedId || issue.carId;
        if (!(state.estoque || []).some(car => String(car.id) === String(id) && !car.trashedAt)) {
            window.showToast?.('O cadastro mudou. Atualize a página antes de abrir a ficha.', 'warning'); return;
        }
        window.openCarDetails(id, 'estoque');
        const sale = issue.module === 'vendas' || issue.field === 'saleLink';
        window.switchCarDetailsTab(sale ? 'docs' : issue.field === 'purchasePrice' ? 'fin' : 'geral');
    }
    else { window.showToast?.('Este vínculo precisa ser revisado pela manutenção. Nenhum dado foi alterado.', 'warning'); return; }
    const fields = {
        model: 'cd-title', plate: 'cd-plate', chassis: 'cd-chassis', purchasePrice: 'cd-buy', purchaseDate: 'cd-purchase-date',
        buyer: 'cd-sell-client', buyerDocument: 'cd-sell-doc', company: 'cd-sell-seller-cnpj', salePrice: 'cd-sell-final-price', saleDate: 'cd-sell-date',
        expenseDate: 'edit-exp-date', expenseValue: 'edit-exp-val', expenseDescription: 'edit-exp-desc', vehicle: 'edit-exp-car'
    };
    if (!relatedId) {
        const target = document.getElementById(fields[issue.field]);
        if (target) { target.classList.add('review-field-highlight'); target.scrollIntoView({ block: 'center' }); target.focus({ preventScroll: true }); }
    }
}
function render() {
    const b = binding;
    const list = document.getElementById('registration-review-items'); list.replaceChildren();
    const scoped = reviewIssuesForSelection(b.report, b.ids);
    const severity = document.getElementById('registration-review-severity').value;
    const module = document.getElementById('registration-review-module').value;
    const filtered = scoped.filter(issue => (!severity || issue.severity === severity) && (!module || issue.module === module));
    const errors = scoped.filter(issue => issue.severity === 'error').length;
    document.getElementById('registration-review-summary').textContent = scoped.length
        ? `${scoped.length} ocorrência(s): ${errors} erro(s) de cadastro ou vínculo e ${scoped.length - errors} aviso(s).`
        : 'Nenhuma inconsistência encontrada nas verificações disponíveis.';
    const scope = b.ids === null ? `${b.report.checkedVehicles} veículos, ${b.report.checkedSales} vendas e ${b.report.checkedExpenses} despesas. Registros na lixeira não entram na conferência.`
        : `${b.ids.length} veículo(s) selecionado(s) para exportação. Despesas vinculadas são conferidas mesmo quando lançadas fora do período da venda.`;
    document.getElementById('registration-review-scope').textContent = scope + ' Esta análise verifica cadastros e vínculos; não confirma o conteúdo dos documentos anexados.';
    document.getElementById('registration-review-result').textContent = `Exibindo ${Math.min(filtered.length, b.limit)} de ${filtered.length} ocorrência(s) com os filtros atuais.`;
    for (const issue of filtered.slice(0, b.limit)) {
        const row = element('li', undefined, 'registration-review-row');
        const content = element('div');
        content.append(element('span', issue.severity === 'error' ? 'Revisar' : 'Atenção', `registration-review-severity ${issue.severity}`),
            element('strong', issue.label), element('p', issue.message));
        const actions = element('div', undefined, 'registration-review-row-actions');
        const open = element('button', issue.module === 'despesas' ? 'Abrir despesa' : issue.carId ? 'Abrir ficha' : 'Orientação', 'btn btn-secondary');
        open.type = 'button'; open.onclick = () => openIssue(issue); actions.append(open);
        for (const id of (issue.relatedVehicleIds || []).slice(0, 3)) {
            const related = element('button', `Comparar #${id}`, 'btn btn-secondary'); related.type = 'button';
            related.onclick = () => openIssue(issue, id); actions.append(related);
        }
        if ((issue.relatedVehicleIds || []).length > 3) actions.append(element('small', 'Há outros cadastros com o mesmo identificador; use a busca do estoque para conferir.'));
        row.append(content, actions); list.append(row);
    }
    if (!filtered.length) list.append(element('li', scoped.length ? 'Nenhuma ocorrência para estes filtros.' : 'Conferência concluída.', 'registration-review-empty'));
    document.getElementById('registration-review-more').hidden = filtered.length <= b.limit;
}
async function refresh() {
    const b = binding, request = ++b.request;
    b.report = null;
    b.panel.hidden = false;
    document.getElementById('registration-review-result').textContent = '';
    document.getElementById('registration-review-scope').textContent = '';
    document.getElementById('registration-review-error').hidden = true;
    document.getElementById('registration-review-summary').textContent = 'Conferindo cadastros…';
    document.getElementById('registration-review-items').replaceChildren();
    document.getElementById('registration-review-more').hidden = true;
    document.getElementById('registration-review-continue').disabled = true;
    document.getElementById('registration-review-refresh').disabled = true;
    try {
        const response = await fetch('/api/crm/review', { cache: 'no-store' });
        if (!response.ok) throw new Error('Não foi possível conferir os cadastros. Tente atualizar a conferência.');
        const report = await response.json();
        if (request !== b.request) return false;
        b.report = report; b.fingerprint = fingerprint(); b.limit = 50; render();
        document.getElementById('registration-review-continue').disabled = false;
        return true;
    } catch (failure) {
        if (request !== b.request) return false;
        const error = document.getElementById('registration-review-error'); error.textContent = failure.message || 'Falha na conferência.'; error.hidden = false;
        document.getElementById('registration-review-summary').textContent = 'Conferência não concluída.';
        return false;
    } finally {
        if (request === b.request) document.getElementById('registration-review-refresh').disabled = false;
    }
}
export function bindRegistrationReview() {
    const panel = document.getElementById('registration-review');
    if (!panel) return;
    if (binding) {
        const next = fingerprint();
        if (!panel.hidden && next !== binding.fingerprint) { binding.fingerprint = next; finish(false); void refresh(); }
        return;
    }
    binding = { panel, request: 0, report: null, ids: null, limit: 50, pending: null, fingerprint: fingerprint() };
    document.getElementById('open-registration-review').onclick = () => {
        window.switchTab?.('estoque');
        finish(false); binding.ids = null;
        document.getElementById('registration-review-severity').value = '';
        document.getElementById('registration-review-module').value = '';
        void refresh(); panel.scrollIntoView({ block: 'start', behavior: 'smooth' });
    };
    document.getElementById('registration-review-close').onclick = closeReview;
    document.getElementById('registration-review-refresh').onclick = () => void refresh();
    for (const id of ['registration-review-severity', 'registration-review-module']) document.getElementById(id).onchange = () => { binding.limit = 50; if (binding.report) render(); };
    document.getElementById('registration-review-more').onclick = () => { binding.limit += 50; render(); };
    document.getElementById('registration-review-continue').onclick = () => finish(true);
    document.getElementById('registration-review-cancel').onclick = () => finish(false);
}
export async function reviewBeforeSalesExport(ids) {
    bindRegistrationReview();
    if (!binding) throw new Error('A conferência está indisponível. Atualize a página.');
    finish(false); binding.ids = ids.map(String);
    document.getElementById('registration-review-severity').value = '';
    document.getElementById('registration-review-module').value = '';
    if (!await refresh()) return false;
    if (!reviewIssuesForSelection(binding.report, binding.ids).length) { binding.panel.hidden = true; return true; }
    document.getElementById('registration-review-export-actions').hidden = false;
    binding.panel.scrollIntoView({ block: 'start', behavior: 'smooth' });
    return new Promise(resolve => { binding.pending = resolve; });
}
