let region = '',
    version = 1;
const extraOp = ['Services', 'GET', '/services/{serviceId}/health', 'Check service health'];
const info = {
    gateway: 'Route requests to registered services and manage authentication for z/OS APIs.',
    apicatalog: 'Browse the services registered with API ML.',
    graphql: 'Explore the demo service registry with GraphQL.',
    cachingservice: 'Retrieve cached service data.',
    discoverableclient: 'Test a sample API ML client.',
    redirectclient: 'Inspect redirect metadata.',
};
function detail(service) {
    const [name, id, s, r, ops] = service;
    version = id === 'gateway' ? version : 1;
    const definition = drafts.has(id) ? jsyaml.load(drafts.get(id)).services[0] : null;
    const base = definition
        ? region + '/' + id + '/' + definition.routes[0].gatewayUrl
        : region + '/' + id + '/api/v' + version;
    main.innerHTML = `<div class="row wrap"><a href="#catalog">${icon('back')} Back to catalog</a><select class="end" aria-label="Gateway" id="region">${choices(['Primary gateway', 'Gateway · apiml2'], region ? 'Gateway · apiml2' : 'Primary gateway')}</select></div>
 <div class="section row wrap"><h1>${name}</h1>${badge(r)}${r ? '<button class="end" id="homepage">Service homepage ↗</button>' : ''}</div>
 <p>${esc(definition?.description || info[id] || 'Service information from the registry.')}</p>
 <div class="meta row"><span>Service ID <code>${id}</code></span><span>Base path <code>${base}</code></span><span>SSO <code>${s ? 'Supported' : 'Not supported'}</code></span></div>
 <div class="detail"><aside class="side panel"><div class="label">Services</div>${data.map(([n, k]) => `<a href="#${k}" class="${id === k ? 'active' : ''}">${n}</a>`).join('')}</aside><section class="operations"></section></div>`;
    $('#region').onchange = (e) => {
        region = e.target.selectedIndex ? '/apiml2' : '';
        detail(service);
    };
    if (r)
        $('#homepage').onclick = () =>
            present(
                name,
                `<p>Preview of the service homepage destination</p><pre>https://demo.example.org${region}/${id}/</pre>`,
            );
    const area = $('.operations');
    if (options.failure === 'missing') {
        area.innerHTML = problem('missing', id);
        return;
    }
    if (!r) {
        area.innerHTML = `<div class="notice">${r === null ? 'No health information is available.' : 'Service offline. The homepage and requests are disabled.'}</div><button id="recover">Simulate recovery</button>`;
        $('#recover').onclick = () => {
            service[3] = true;
            ops.push(['Status', 'GET', '/status', 'Read service status']);
            detail(service);
        };
        return;
    }
    if (id === 'graphql') {
        playground(area);
        return;
    }
    const list =
        version === 2
            ? [
                  ...ops
                      .filter((o) => o[2] !== '/auth/verify')
                      .map((o) => (o[2] === '/services' ? [...o.slice(0, 3), 'List services by status'] : o)),
                  extraOp,
              ]
            : ops;
    area.innerHTML = `<div class="row wrap bar">${id === 'gateway' ? `<select aria-label="API version" id="version">${choices(['v1.0.0', 'v2.0.0'], 'v' + version + '.0.0')}</select><button id="compare">Compare versions</button>` : '<strong>v1.0.0</strong>'}<small class="end">OpenAPI 3.0 · Demo</small></div>
 <div class="tabs row wrap">${['Endpoints', 'Schemas', 'API information'].map((t) => `<button>${t}</button>`).join('')}</div><div id="view"></div>`;
    if ($('#version')) {
        $('#version').onchange = (e) => {
            version = e.target.selectedIndex + 1;
            detail(service);
        };
        $('#compare').onclick = () => compareVersions();
    }
    const view = $('#view');
    function select(i) {
        area.querySelectorAll('.tabs button').forEach((b, j) => b.setAttribute('aria-pressed', j === i));
        if (i === 2) {
            view.innerHTML = `<div class="panel box"><h3>${name}</h3><p>API ID</p><code>${esc(definition?.apiInfo[0].apiId || 'zowe.apiml.' + id)}</code>${options.hidden ? '' : `<p>Instance URL</p><code>${esc(definition?.instanceBaseUrls[0] || 'https://' + id + '.example.org:8443')}</code>`}<p>Gateway URL</p><code>https://demo.example.org${base}</code><p>Authentication</p><strong>${s ? 'Single sign-on' : 'Service credentials'}</strong></div>`;
            return;
        }
        if (['doc', 'invalid'].includes(options.failure)) {
            view.innerHTML = problem(options.failure, id);
            return;
        }
        if (i === 1) {
            const models = {
                Service: { serviceId: 'string', title: 'string', status: 'UP | DOWN | UNKNOWN' },
                Error: { message: 'string', status: 'integer' },
                ...(id === 'gateway'
                    ? {
                          Login: { username: 'string', password: 'string' },
                          Version: { apiml: { version: 'string' } },
                      }
                    : {}),
            };
            view.innerHTML =
                '<div class="panel">' +
                Object.entries(models)
                    .map(
                        ([k, v]) =>
                            `<details><summary>${k}<span class="end">${icon('down')}</span></summary><div class="body"><pre>${JSON.stringify(v, null, 2)}</pre></div></details>`,
                    )
                    .join('') +
                '</div>';
            return;
        }
        view.innerHTML = search('op', 'Filter by method, path, or description') + '<div id="ops"></div>';
        function filter() {
            const matches = list.filter((o) =>
                o.join(' ').toLowerCase().includes($('#op').value.trim().toLowerCase()),
            );
            $('#ops').innerHTML =
                [...new Set(matches.map((o) => o[0]))]
                    .map(
                        (g) =>
                            `<h3>${g}</h3><div class="panel">${matches
                                .filter((o) => o[0] === g)
                                .map(
                                    (o) =>
                                        `<details data-index="${list.indexOf(o)}"><summary><span class="method ${o[1] === 'POST' ? 'post' : ''}">${o[1]}</span><code>${o[2]}</code><small>${o[3]}</small><span class="end">${icon('down')}</span></summary><div class="body"></div></details>`,
                                )
                                .join('')}</div>`,
                    )
                    .join('') || '<p>No matching endpoints.</p>';
            for (const item of view.querySelectorAll('details'))
                requestPanel(item.querySelector('.body'), list[item.dataset.index], base);
        }
        $('#op').oninput = filter;
        filter();
    }
    area.querySelectorAll('.tabs button').forEach((b, i) => (b.onclick = () => select(i)));
    select(0);
}
function compareVersions() {
    present(
        'Compare API versions',
        `<p>API Gateway</p><div class="row wrap"><select aria-label="From version" id="from"><option>1.0.0</option><option>2.0.0</option></select>→<select aria-label="To version" id="to"><option>2.0.0</option><option>1.0.0</option></select></div><div id="diff"></div>`,
    );
    function diff() {
        const forward = $('#from').selectedIndex === 0;
        $('#diff').innerHTML =
            $('#from').value === $('#to').value
                ? '<p>Both versions are identical.</p>'
                : '<p>1 added · 1 changed · 1 removed</p><div class="panel">' +
                  [
                      [
                          forward ? 'Added' : 'Removed',
                          extraOp[2],
                          'GET · Returns health information for one service.',
                      ],
                      [
                          'Changed',
                          '/services',
                          forward
                              ? 'GET · Added optional status filter (UP or DOWN).'
                              : 'GET · Removed the status filter.',
                      ],
                      [forward ? 'Removed' : 'Added', '/auth/verify', 'POST · Verify authentication.'],
                  ]
                      .map(
                          ([kind, url, msg]) =>
                              `<details><summary><strong>${kind}</strong><code>${url}</code>${icon('down')}</summary><div class="body">${msg}</div></details>`,
                      )
                      .join('') +
                  '</div>';
    }
    $('#from').onchange = $('#to').onchange = diff;
    diff();
}
const registry = () =>
    data.map(([title, serviceId, , r]) => ({
        title,
        serviceId,
        status: r === null ? 'UNKNOWN' : r ? 'UP' : 'DOWN',
    }));
function requestPanel(el, [group, method, path, description], base) {
    const param = path.match(/\{(\w+)\}/)?.[1],
        login = path === '/auth/login',
        filter = version === 2 && path === '/services';
    const url = 'https://demo.example.org' + base + path;
    el.innerHTML = `<p>${description}</p><pre>${method} ${url}</pre>
 ${login ? '<div class="notice">This endpoint can require separate credentials. Use only sample values.</div>' : ''}
 <div class="row wrap"><button class="try">Try it out</button><small>${method === 'POST' ? '204 No Content' : '200 OK · application/json'} · Simulated</small></div>
 <form hidden class="request">
 ${param ? `<label>${param}<input name="param" required value="${param === 'key' ? 'sample' : 'gateway'}"></label>` : ''}
 ${filter ? '<label>Status<select name="status"><option>All</option><option>UP</option><option>DOWN</option></select></label>' : ''}
 ${method === 'POST' ? `<label>Request body · application/json<textarea name="body" rows="4">${login ? '{"username":"demo","password":"demo"}' : '{}'}</textarea></label>` : ''}
 <label>Authorization<select name="auth"><option>Demo session</option><option>No credentials</option></select></label>
 <button class="primary">Execute example</button><div class="reply" aria-live="polite"></div></form>`;
    const form = el.querySelector('form');
    el.querySelector('.try').onclick = (e) => {
        form.hidden = !form.hidden;
        e.target.textContent = form.hidden ? 'Try it out' : 'Cancel';
    };
    form.onsubmit = (e) => {
        e.preventDefault();
        const f = Object.fromEntries(new FormData(form)),
            out = el.querySelector('.reply');
        const endpoint =
            url.replace('{' + param + '}', encodeURIComponent(f.param || '')) +
            (filter && f.status !== 'All' ? '?status=' + f.status : '');
        let body;
        try {
            body = JSON.parse(f.body || '{}');
        } catch {
            return (out.textContent = 'Invalid JSON. Check the request body.');
        }
        const item = registry().find((x) => x.serviceId === f.param);
        const status =
            f.auth === 'No credentials' || (login && (body?.username !== 'demo' || body?.password !== 'demo'))
                ? '401 Unauthorized'
                : param === 'serviceId' && !item
                  ? '404 Not Found'
                  : method === 'POST'
                    ? '204 No Content'
                    : '200 OK';
        const payload = status.startsWith('4')
            ? { message: status }
            : path === '/services'
              ? registry().filter((x) => !filter || f.status === 'All' || x.status === f.status)
              : path === '/version'
                ? { apiml: { version: '3.5.2' } }
                : item ||
                  {
                      '/auth/keys/public': { key: 'DEMO_PUBLIC_KEY' },
                      '/cache/{key}': { key: f.param, value: 'Example' },
                      '/greeting': { message: 'Hello' },
                      '/redirect': { location: '/catalog' },
                  }[path] || { status: 'UP' };
        const empty = status.startsWith('204');
        out.innerHTML = `<h3>Response · ${status}</h3>
            <div class="tabs row wrap">
              <button type="button" aria-pressed="true">Body</button>
              <button type="button" aria-pressed="false">Headers</button>
              <button type="button" aria-pressed="false">Code examples</button>
            </div>
            <section><pre>${empty ? 'No content' : esc(JSON.stringify(payload, null, 2))}</pre></section>
            <section hidden><pre>${empty ? '' : 'Content-Type: application/json\n'}Cache-Control: no-store\nX-Demo: true</pre></section>
            <section hidden><select aria-label="Code example"><option>cURL</option><option>JavaScript</option><option>Python</option></select><pre class="snippet"></pre></section>
            <button type="button" class="copy">Copy body</button>`;
        const buttons = out.querySelectorAll('.tabs button');
        const panels = out.querySelectorAll('section');
        buttons.forEach(
            (b, i) =>
                (b.onclick = () => {
                    buttons.forEach((btn, j) => btn.setAttribute('aria-pressed', j === i));
                    panels.forEach((panel, j) => (panel.hidden = i !== j));
                    out.querySelector('.copy').textContent = ['Copy body', 'Copy headers', 'Copy code'][i];
                }),
        );
        const picker = out.querySelector('select'),
            snippet = out.querySelector('.snippet');
        picker.onchange = () => {
            const headers = {
                ...(f.body ? { 'Content-Type': 'application/json' } : {}),
                ...(f.auth === 'Demo session' ? { Authorization: 'Bearer DEMO' } : {}),
            };
            const json = JSON.stringify,
                quoted = (x) => "'" + x.replaceAll("'", "'\\''") + "'";
            snippet.textContent = [
                `curl -X ${method} '${endpoint.replaceAll("'", '%27')}' ${Object.entries(headers)
                    .map(([k, v]) => "-H '" + k + ': ' + v + "'")
                    .join(' ')}${f.body ? ' --data ' + quoted(f.body) : ''}`,
                `fetch("${endpoint}", ${json({ method, headers, body: f.body }, null, 2)})`,
                `import requests\nrequests.${method.toLowerCase()}("${endpoint}", headers=${json(headers)}${f.body ? ', data=' + json(f.body) : ''})`,
            ][picker.selectedIndex];
        };
        picker.onchange();
        out.querySelector('.copy').onclick = () =>
            copyText(out.querySelector('section:not([hidden]) pre').textContent);
    };
}
function playground(area) {
    const definition =
        'type Service { serviceId: ID!, title: String!, status: String! }\ntype Query { services: [Service!]!, service(id: ID!): Service }';
    let schema = graphLib.buildSchema(definition),
        active = 0,
        number = 1,
        history = [],
        tabs = [
            {
                name: 'Service',
                query: 'query Service($id: ID!) {\n  service(id: $id) {\n    serviceId\n    title\n    status\n  }\n}',
                vars: '{"id":"gateway"}',
            },
        ];
    area.innerHTML = `<div class="row wrap"><h2>GraphQL playground</h2><small>Local schema</small></div>
 <div class="row wrap bar" id="gtools"><button>Docs</button><button>History</button><button>Refetch schema</button><button>Settings</button><button>Shortcuts</button></div>
 <div class="row wrap tabs" id="gtabs"></div>
 <div class="grid graph"><div><label>Query<textarea rows="11" spellcheck="false" id="gquery"></textarea></label><label>Variables · JSON<textarea rows="3" id="variables"></textarea></label></div>
 <div><div class="row wrap">Result<button class="end" id="copyresult">Copy</button></div><pre id="result" aria-live="polite"></pre></div></div>
 <button class="primary" id="execute">Run query ${icon('arrow')}</button>`;
    const editor = $('#gquery'),
        vars = $('#variables'),
        output = $('#result');
    function draw() {
        $('#gtabs').innerHTML =
            tabs.map((t, i) => `<button aria-pressed="${i === active}">${t.name}</button>`).join('') +
            '<button>+ Tab</button><button ' +
            (tabs.length === 1 ? 'disabled' : '') +
            '>Close tab</button>';
        $('#gtabs')
            .querySelectorAll('button')
            .forEach(
                (b, i) =>
                    (b.onclick = () => {
                        if (i < tabs.length) active = i;
                        else if (i === tabs.length) {
                            active = tabs.length;
                            tabs.push({
                                name: 'Query ' + ++number,
                                query: '{ services { title status } }',
                                vars: '{}',
                            });
                        } else {
                            tabs.splice(active, 1);
                            active = Math.max(0, active - 1);
                        }
                        draw();
                    }),
            );
        const t = tabs[active];
        editor.value = t.query;
        vars.value = t.vars;
        output.textContent = t.result || 'Run your query to see results.';
        editor.oninput = () => (t.query = editor.value);
        vars.oninput = () => (t.vars = vars.value);
    }
    function run() {
        const t = tabs[active];
        try {
            const variableValues = JSON.parse(vars.value);
            const result = graphLib.graphqlSync({
                schema,
                source: editor.value,
                rootValue: { services: registry, service: ({ id }) => registry().find((s) => s.serviceId === id) },
                variableValues,
            });
            t.result = JSON.stringify(result, null, 2);
            history.unshift({ ...t });
        } catch (e) {
            t.result = 'Check variables and query. ' + e.message;
        }
        output.textContent = t.result;
    }
    $('#execute').onclick = run;
    $('#copyresult').onclick = () => copyText(output.textContent);
    area.onkeydown = (e) => {
        if (e.key === 'Enter' && (e.ctrlKey || e.metaKey)) {
            e.preventDefault();
            run();
        }
    };
    const actions = [
        () =>
            present(
                'Documentation explorer',
                '<p>Query the local API ML service registry.</p>' +
                    definition
                        .split('\n')
                        .reverse()
                        .map(
                            (line) =>
                                `<details><summary>${line.split(' ')[1]} ${icon('down')}</summary><pre>${line.replaceAll(', ', '\n  ')}</pre></details>`,
                        )
                        .join(''),
            ),
        () => {
            present(
                'Query history',
                history
                    .map(
                        (t, i) => `<button class="history" data-item="${i}">${esc(t.query.slice(0, 60))}</button>`,
                    )
                    .join('') || '<p>Run a query to start your history.</p>',
            );
            modal.querySelectorAll('.history').forEach(
                (b) =>
                    (b.onclick = () => {
                        tabs[active] = { ...history[b.dataset.item], name: tabs[active].name };
                        modal.close();
                        draw();
                    }),
            );
        },
        () => {
            schema = graphLib.buildSchema(definition);
            notify('Local schema refreshed');
        },
        () =>
            present(
                'Editor settings',
                `<label>Font size<select id="font">${choices(['14px', '16px', '18px'], editor.style.fontSize || '14px')}</select></label>`,
                'Apply',
                () => {
                    editor.style.fontSize = vars.style.fontSize = output.style.fontSize = $('#font').value;
                    modal.close();
                },
            ),
        () =>
            present(
                'Keyboard shortcuts',
                '<p>Run query with ⌘ Enter or Ctrl Enter. Use Tab to move between controls and Escape to close dialogs.</p>',
            ),
    ];
    $('#gtools')
        .querySelectorAll('button')
        .forEach((b, i) => (b.onclick = actions[i]));
    draw();
}
