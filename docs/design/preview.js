const options = {
    deployment: 'Integrated API ML',
    failure: 'none',
    login: 'Normal',
    role: 'Administrator',
    theme: 'Zowe',
    hidden: false,
};
const esc = (value) =>
    String(value ?? '')
        .replaceAll('&', '&amp;')
        .replaceAll('<', '&lt;')
        .replaceAll('>', '&gt;')
        .replaceAll('"', '&quot;')
        .replaceAll("'", '&#39;');
const choices = (list, current) =>
    list.map((x) => `<option ${x === current ? 'selected' : ''}>${esc(x)}</option>`).join('');
let messageTimer;
function notify(msg) {
    $('#toast').textContent = msg;
    clearTimeout(messageTimer);
    messageTimer = setTimeout(() => ($('#toast').textContent = ''), 3500);
}
async function copyText(value) {
    try {
        await navigator.clipboard.writeText(value);
        notify('Copied to clipboard');
        return true;
    } catch {
        const field = document.createElement('textarea');
        field.value = value;
        (modal.open ? modal : document.body).append(field);
        field.select();
        const ok = document.execCommand('copy');
        field.remove();
        notify(ok ? 'Copied to clipboard' : 'Select the text to copy manually');
        return ok;
    }
}
function present(title, body, button = 'Done', submit, back, step) {
    modal.className = 'admin';
    showAdminStep(title, body, button, submit, back, step);
    if (!modal.open) modal.showModal();
}
const states = {
    none: 'Normal',
    auth: 'Authentication offline',
    offline: 'Catalog unavailable',
    empty: 'Empty catalog',
    catalog: 'Catalog connection failed',
    doc: 'Document unavailable',
    invalid: 'Invalid OpenAPI document',
    missing: 'Service missing',
    loading: 'Loading catalog',
};
function preferences() {
    const select = (key, label, list) =>
        `<label>${label}<select name="${key}">${choices(list, options[key])}</select></label>`;
    present(
        'Preview settings',
        `<p>Explore deployments, permissions and recovery flows with sample data.</p>
 ${select('deployment', 'Deployment', ['Integrated API ML', 'Standalone Gateway'])}
 <label>System state<select name="failure">${Object.entries(states)
     .map(([k, v]) => `<option value="${k}" ${options.failure === k ? 'selected' : ''}>${v}</option>`)
     .join('')}</select></label>
 ${select('login', 'Sign-in scenario', ['Normal', 'Invalid credentials', 'Password expired', 'Account suspended', 'Session expired'])}
 ${select('role', 'Static onboarding access', ['Administrator', 'Copy only'])}
 ${select('theme', 'Branding', ['Zowe', 'Enterprise blue'])}
 <label>Instance information<select name="hidden">${choices(['Visible', 'Hidden'], options.hidden ? 'Hidden' : 'Visible')}</select></label>`,
        'Apply preview',
        () => {
            const values = Object.fromEntries(new FormData($('dialog form')));
            Object.assign(options, values, { hidden: values.hidden === 'Hidden' });
            ready = options.failure !== 'auth';
            modal.close();
            if (!ready || options.login !== 'Normal') {
                let dest = currentPage() === 'home' ? 'catalog' : currentPage();
                setSession(false);
                go('home');
                signIn(dest);
                return;
            }
            const issue = options.failure;
            go(
                ['doc', 'invalid', 'missing'].includes(issue)
                    ? 'gateway'
                    : ['loading', 'empty', 'catalog'].includes(issue)
                      ? 'catalog'
                      : issue === 'offline' || (issue === 'none' && currentPage() === 'home')
                        ? 'home'
                        : currentPage(),
            );
        },
    );
}
const descriptions = {
    catalog: [
        'Catalog connection failed',
        'The service registry did not respond.',
        'Check the connection to API ML and try again.',
    ],
    offline: [
        'Catalog unavailable',
        'No API Catalog instance is running.',
        'Check the Catalog deployment and refresh the status.',
    ],
    doc: [
        'Documentation unavailable',
        'The service did not return an API definition.',
        'Check the documentation URL and retry.',
    ],
    invalid: [
        'Invalid OpenAPI document',
        'The definition is missing a required paths section.',
        'Provide a corrected definition and retry.',
    ],
    missing: [
        'Service not found',
        'This service is no longer registered.',
        'Check the service ID or return to the Catalog.',
    ],
};
function problem(type, id = 'apicatalog') {
    const [heading, why, action] = descriptions[type];
    return `<section class="panel box" role="alert"><h2>${heading}</h2><p>${why} ${action}</p><pre>Sample diagnostic · DEMO-${type.toUpperCase()}\nService ID   ${esc(id)}</pre><div class="row wrap"><button class="primary" onclick="options.failure='none';render()">Retry</button><button onclick="copyText(this.parentElement.parentElement.innerText)">Copy diagnostics</button></div></section>`;
}
function services() {
    return options.failure === 'empty' ? [] : [...data].sort((a, b) => a[0].localeCompare(b[0]));
}
function currentPage() {
    return (
        location.hash
            .slice(1)
            .replace(/^\/service\//, '')
            .replace(/^\/dashboard$/, 'catalog') || 'home'
    );
}
function go(page) {
    history.replaceState(null, '', '#' + encodeURIComponent(page));
    render();
}
const sessionKey = 'apiml-design-session-v2';
try {
    signed = localStorage.getItem(sessionKey) === 'demo';
} catch {}
function setSession(active) {
    signed = active;
    try {
        if (active) localStorage.setItem(sessionKey, 'demo');
        else localStorage.removeItem(sessionKey);
    } catch {}
}
addEventListener('storage', (e) => {
    if (e.key !== sessionKey) return;
    signed = e.newValue === 'demo';
    if (modal.open) modal.close();
    if (signed) go(target);
    else go('home');
    notify(signed ? 'Signed in from another tab' : 'Signed out from another tab');
});
function signIn(page) {
    target = page;
    const state = options.login;
    const expired = state === 'Password expired';
    const blocked = !ready || state === 'Account suspended';
    const msg = !ready
        ? 'Authentication is unavailable. Restore the demo service to try again.'
        : {
              'Session expired': 'Your session expired. Sign in to resume.',
              'Account suspended': 'Account suspended. Contact your administrator.',
              'Invalid credentials': 'The previous sign-in failed. Try the demo account again.',
              'Password expired': 'Your password expired. Choose a new demo password.',
          }[state];
    const pass = (label, name, val) =>
        `<label>${label}<input type="password" autocomplete="off" name="${name}" required value="${val}"></label>`;
    present(
        expired ? 'Update demo password' : 'Sign in to API Catalog',
        `<small>Simulation only. Use the sample values. Never enter real credentials.</small>
 ${msg ? `<div class="notice" role="alert">${msg}</div>` : ''}
 ${
     blocked
         ? ''
         : `<label>Username<input name="user" autocomplete="off" required value="demo"></label>
 ${pass('Demo password', 'password', state === 'Invalid credentials' ? 'wrong' : 'demo')}
 ${expired ? pass('New demo password', 'newPass', '') + pass('Confirm new password', 'confirm', '') : '<small>Username and password are both “demo”.</small>'}
 <small id="caps"></small><p role="alert" id="authError"></p>
 ${expired ? '' : '<button type="button" id="oidc">Continue with demo SSO</button>'}`
 }`,
        blocked ? 'Reset scenario' : expired ? 'Update and sign in' : 'Sign in',
        () => {
            if (blocked) {
                options.failure = 'none';
                ready = true;
                options.login = 'Normal';
                home();
                return signIn(page);
            }
            const f = Object.fromEntries(new FormData($('dialog form')));
            if (f.user !== 'demo' || f.password !== 'demo')
                return ($('#authError').textContent = 'Incorrect demo credentials. Use demo for both fields.');
            if (expired && (f.newPass.length < 8 || f.newPass !== f.confirm || f.newPass === f.password))
                return ($('#authError').textContent =
                    'Enter matching new passwords of at least eight characters.');
            finish();
        },
    );
    function finish() {
        options.login = 'Normal';
        setSession(true);
        modal.close();
        go(target);
        if (expired) notify('Demo password updated');
    }
    if ($('#oidc'))
        $('#oidc').onclick = () =>
            present(
                'Demo identity provider',
                '<p>Continue as demo@example.org. This simulation stays on your device.</p>',
                'Continue',
                finish,
            );
    $('dialog form').onkeyup = (e) => {
        if ($('#caps')) $('#caps').textContent = e.getModifierState?.('CapsLock') ? 'Caps Lock is on' : '';
    };
}
let loadingTimer;
function render() {
    clearTimeout(loadingTimer);
    let page = currentPage();
    if (page === 'home' && location.hash === '#home') target = 'catalog';
    if (options.failure === 'offline' && page !== 'home') {
        page = 'home';
        history.replaceState(null, '', '#home');
    }
    if (!signed && page !== 'home') {
        const dest = page;
        history.replaceState(null, '', '#home');
        page = 'home';
        signIn(dest);
    }
    const service = data.find((x) => x[1] === page);
    document.body.classList.toggle('enterprise', options.theme !== 'Zowe');
    $('.brand').lastChild.textContent =
        options.theme === 'Zowe' ? 'Zowe API Mediation Layer' : 'Enterprise API Hub';
    $('nav').innerHTML =
        '<a href="#home">Overview</a><a href="#catalog">API Catalog</a>' +
        (options.theme === 'Zowe' ? '' : '<a href="#guide">Guide</a>');
    document
        .querySelectorAll('nav a')
        .forEach((a) => a.classList.toggle('active', a.hash === '#' + (service ? 'catalog' : page)));
    $('#account').textContent = signed ? 'Demo · Sign out' : 'Sign in';
    $('#account').onclick = () => {
        if (!signed) return signIn('catalog');
        setSession(false);
        query = '';
        sso = false;
        statusFilter = 'All statuses';
        go('home');
    };
    if (page === 'home') {
        home();
        if (options.deployment === 'Standalone Gateway') {
            $('.grid .panel .line:last-child').outerHTML =
                `<div class="row line">Discovery Service<strong class="end">2 instances</strong></div><div class="row line">API Catalog<span class="end">${badge(options.failure !== 'offline')}</span></div>`;
        }
        if (options.failure === 'offline') {
            $('.hero a').outerHTML = '<button disabled>Catalog unavailable</button>';
            $('.hero').insertAdjacentHTML('afterend', problem('offline'));
        }
    } else if (page === 'guide')
        main.innerHTML =
            '<h1>Developer guide</h1><p>Open API Gateway to compare versions and run a sample request. Choose GraphQL Explorer to query services.</p><a class="crumb" href="#catalog">Open Catalog →</a>';
    else if (page === 'catalog') {
        if (options.failure === 'loading') {
            main.innerHTML =
                '<h1>API Catalog</h1><div class="panel empty" role="status">Loading services… <progress></progress></div>';
            loadingTimer = setTimeout(() => {
                options.failure = 'none';
                render();
            }, 1700);
        } else catalog();
    } else if (service) detail(service);
    else
        main.innerHTML =
            '<a class="crumb" href="#catalog">← Back to catalog</a><h1>Page not found</h1><p>Check the link or select a service from the Catalog.</p>';
    document.title = $('h1').textContent + ' · API ML';
    scrollTo(0, 0);
}
window.onhashchange = () => {
    if (modal.open) modal.close();
    render();
};
render();
