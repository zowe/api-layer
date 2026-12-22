const methods = [
    'Static onboarding',
    'Plain Java Enabler',
    'Spring Enabler',
    'Micronaut Enabler',
    'Node JS Enabler',
    'Python Enabler',
    'Direct Call to Eureka',
];
function onboard() {
    let unresolved = false,
        method = 0,
        stage = 0,
        imported = '',
        routeCount = 1,
        apiCount = 1,
        instanceCount = 1;
    const d = {
        id: 'inventory',
        title: 'Inventory API',
        description: 'View inventory items.',
        base0: 'https://inventory.example.org:8443',
        discovery: 'https://discovery.example.org:10011/eureka',
        home: '/',
        health: '/application/health',
        status: '/application/info',
        gateway0: 'api/v1',
        path0: '/inventory',
        api0: 'example.inventory',
        version0: '1.0.0',
        swagger0: 'https://inventory.example.org:8443/openapi.json',
        route0: 'api/v1',
        scheme: 'bypass',
        protocol: 'TLSv1.2',
        verify: 'Yes',
        ip: '127.0.0.1',
        tile: 'inventory',
        port: '8443',
    };
    const range = (n) => Array.from({ length: n }, (_, i) => i);
    const clean = (x) => String(x || '').replace(/^\//, '');
    function readConfig(text) {
        if (text.length > 100000) throw Error('Use a sample under 100 KB.');
        const cfg = jsyaml.load(text, { schema: jsyaml.JSON_SCHEMA });
        if (!cfg || typeof cfg !== 'object') throw Error('Expected a service configuration.');
        const raw = cfg.services?.[0] || cfg.apiml?.service || cfg;
        const instance = cfg.instance || {},
            meta = instance.metadata || {};
        for (const key of ['routes', 'apiInfo', 'instanceBaseUrls']) {
            if (raw[key] !== undefined && (!Array.isArray(raw[key]) || raw[key].length > 50))
                throw Error('Use a list of up to 50 entries for ' + key + '.');
        }
        if (!raw.serviceId && !instance.app) throw Error('Missing serviceId or instance.app.');
        if (cfg.services) method = 0;
        else if (cfg.spring) method = 2;
        else if (cfg.apiml) method = 3;
        else if (cfg.instance && ![4, 5, 6].includes(method)) method = 4;
        else if (!cfg.instance) method = 1;
        unresolved = false;
        const read = (key, val) => {
            if (typeof val === 'string' && val.includes('${')) {
                val = val
                    .replace(
                        /\$\{apiml[.]service[.](scheme|hostname|port|serviceId|contextPath)\}/g,
                        (token, key) => raw[key] ?? token,
                    )
                    .replaceAll('${apiml.service.serviceId}', raw.serviceId ?? '');
                if (val.includes('${')) {
                    unresolved = true;
                    return;
                }
            }
            if (['string', 'number'].includes(typeof val)) d[key] = String(val);
        };
        read('id', raw.serviceId || instance.app);
        read('title', raw.title || meta['apiml.service.title']);
        read('description', raw.description || meta['apiml.service.description']);
        read(
            'base0',
            raw.baseUrl ||
                (raw.hostname
                    ? `${raw.scheme || 'https'}://${raw.hostname}:${raw.port || 443}`
                    : instance.hostname || instance.hostName
                      ? `https://${instance.hostname || instance.hostName}:${instance.securePort?.$ || instance.securePort || 443}`
                      : undefined),
        );
        read('home', raw.homePageRelativeUrl);
        read('status', raw.statusPageRelativeUrl);
        read('health', raw.healthCheckRelativeUrl);
        read('ip', raw.serviceIpAddress || instance.ipAddr);
        read(
            'tile',
            raw.catalogUiTileId ||
                raw.catalog?.tile?.id ||
                raw.catalog?.[0]?.tile?.id ||
                meta['apiml.catalog.tile.id'],
        );
        read('scheme', raw.authentication?.scheme);
        read('applid', raw.authentication?.applid);
        read('protocol', raw.ssl?.protocol);
        if (raw.ssl?.verifySslCertificatesOfServices === false) d.verify = 'No';
        if (raw.discoveryServiceUrls)
            read(
                'discovery',
                []
                    .concat(raw.discoveryServiceUrls)
                    .filter((x) => typeof x === 'string')
                    .join(', '),
            );
        if (cfg.eureka?.host)
            read(
                'discovery',
                `${cfg.eureka.ssl ? 'https' : 'http'}://${cfg.eureka.host}:${cfg.eureka.port || 10011}${cfg.eureka.servicePath || '/eureka'}`,
            );
        if (raw.instanceBaseUrls?.length) {
            instanceCount = raw.instanceBaseUrls.length;
            raw.instanceBaseUrls.forEach((v, i) => read('base' + i, v));
        }
        if (raw.routes?.length) {
            routeCount = raw.routes.length;
            raw.routes.forEach((r, i) => {
                read('gateway' + i, clean(r.gatewayUrl));
                read('path' + i, r.serviceRelativeUrl || r.serviceUrl);
            });
        }
        if (raw.apiInfo?.length) {
            apiCount = raw.apiInfo.length;
            raw.apiInfo.forEach((a, i) => {
                read('api' + i, a.apiId);
                read('route' + i, clean(a.gatewayUrl));
                read('version' + i, a.version);
                read('swagger' + i, a.swaggerUrl || '');
            });
        }
        if (cfg.instance) {
            read('api0', meta['apiml.apiInfo.0.apiId']);
            read('swagger0', meta['apiml.apiInfo.0.swaggerUrl']);
            read('path0', meta['apiml.routes.api_v1.serviceUrl']);
            read('gateway0', clean(meta['apiml.routes.api_v1.gatewayUrl']));
        }
    }
    function field(key, label, type = 'text', pattern = '', optional = false) {
        return `<label>${label}<input name="${key}" type="${type}" value="${esc(d[key])}" ${optional ? '' : 'required'} ${pattern ? 'pattern="' + pattern + '"' : ''}></label>`;
    }
    const select = (key, label, list) =>
        `<label>${label}<select name="${key}">${choices(list, d[key])}</select></label>`;
    function collect() {
        for (const [key, value] of new FormData($('dialog form')))
            if (typeof value === 'string') d[key] = value.trim();
    }
    const routes = () =>
        range(routeCount).map((i) => ({
            gatewayUrl: clean(d['gateway' + i]),
            [method ? 'serviceUrl' : 'serviceRelativeUrl']: d['path' + i],
        }));
    function config() {
        const urls = range(instanceCount).map((i) => d['base' + i]),
            base = new URL(urls[0]);
        const discoveryServiceUrls = d.discovery.split(',').map((x) => x.trim());
        const apiInfo = range(apiCount).map((i) => ({
            apiId: d['api' + i],
            version: d['version' + i],
            gatewayUrl: d['route' + i],
            ...(d['swagger' + i] ? { swaggerUrl: d['swagger' + i] } : {}),
        }));
        const service = {
            serviceId: d.id,
            title: d.title,
            description: d.description,
            homePageRelativeUrl: d.home,
            statusPageRelativeUrl: d.status,
            healthCheckRelativeUrl: d.health,
            routes: routes(),
            authentication: { scheme: d.scheme, ...(d.applid ? { applid: d.applid } : {}) },
            apiInfo,
        };
        if (!method)
            return {
                services: [{ ...service, instanceBaseUrls: urls, catalogUiTileId: d.tile }],
                catalogUiTiles: { [d.tile]: { title: d.title, description: d.description } },
            };
        const ssl = { verifySslCertificatesOfServices: d.verify === 'Yes', protocol: d.protocol };
        Object.assign(service, {
            baseUrl: d.base0,
            serviceIpAddress: d.ip,
            discoveryServiceUrls,
            ssl,
            catalog: { tile: { id: d.tile, title: d.title } },
        });
        if (method === 1) return service;
        const port = Number(base.port || (base.protocol === 'https:' ? 443 : 80));
        if (method < 4)
            return {
                ...(method === 2
                    ? { spring: { application: { name: d.id } } }
                    : { micronaut: { application: { name: d.id } } }),
                apiml: {
                    enabled: true,
                    service: {
                        ...service,
                        hostname: base.hostname,
                        port,
                        scheme: base.protocol.slice(0, -1),
                        contextPath: base.pathname,
                    },
                },
            };
        const meta = {
            'apiml.service.title': d.title,
            'apiml.service.description': d.description,
            'apiml.catalog.tile.id': d.tile,
            'apiml.authentication.scheme': d.scheme,
        };
        routes().forEach((r) => {
            const key = 'apiml.routes.' + r.gatewayUrl.replace('/', '_');
            meta[key + '.gatewayUrl'] = r.gatewayUrl;
            meta[key + '.serviceUrl'] = r.serviceUrl;
        });
        apiInfo.forEach((api, i) =>
            Object.entries(api).forEach(([k, v]) => (meta['apiml.apiInfo.' + i + '.' + k] = v)),
        );
        const discovery = new URL(discoveryServiceUrls[0]);
        const instance = {
            app: d.id,
            hostname: base.hostname,
            ipAddr: d.ip,
            instanceId: base.hostname + ':' + d.id + ':' + port,
            [base.protocol === 'https:' ? 'securePort' : 'port']: { $: port, '@enabled': true },
            homePageUrl: base.origin + d.home,
            healthCheckUrl: base.origin + d.health,
            statusPageUrl: base.origin + d.status,
            metadata: meta,
        };
        if (method === 6) return { instance };
        if (method === 5) {
            instance.hostName = instance.hostname;
            delete instance.hostname;
            instance.port = port;
            instance.securePort = port;
            instance.securePortEnabled = base.protocol === 'https:';
        }
        return {
            eureka: {
                host: discovery.hostname,
                port: Number(discovery.port || 443),
                ssl: discovery.protocol === 'https:',
                servicePath: discovery.pathname,
            },
            instance,
            ssl,
        };
    }
    function draw() {
        const labels = ['Method', 'Basics', 'Connection', 'Routes', 'Authentication', 'API information', 'Review'];
        const save = !method && options.role === 'Administrator';
        const address = (key, label) => field(key, label, 'url', 'https?://.+');
        let content = '',
            yaml = '';
        if (stage === 0)
            content = `<p>Choose an integration method or prefill the wizard from a sample file.</p>
 <label>Method<select id="method">${choices(methods, methods[method])}</select></label>
 <div id="methodHelp"></div>
 <label>Import sample YAML<input type="file" id="yaml" accept=".yaml,.yml,.json"></label><small>Use non-sensitive samples only. Imports the first service and supported fields. Check defaults before saving.</small><p id="fileStatus" role="status">${esc(imported)}</p>`;
        if (stage === 1)
            content =
                field('id', 'Service ID', 'text', '[a-z][a-z0-9]{0,39}') +
                '<small>Start with a lowercase letter. Use lowercase letters and digits.</small>' +
                field('title', 'Display name') +
                field('description', 'Description') +
                field('tile', 'Catalog tile ID');
        if (stage === 2)
            content =
                range(method ? 1 : instanceCount)
                    .map((i) => address('base' + i, 'Instance base URL ' + (i + 1)))
                    .join('') +
                (method
                    ? field('discovery', 'Discovery URLs · comma separated') + field('ip', 'Instance IP address')
                    : '<button type="button" id="add">+ Instance</button>') +
                field('home', 'Homepage path') +
                field('status', 'Status path') +
                field('health', 'Health path');
        if (stage === 3)
            content =
                `<small>Map a gateway path such as api/v1 to your service.</small>` +
                range(routeCount)
                    .map(
                        (i) =>
                            field('gateway' + i, 'Gateway route ' + (i + 1), 'text', '/?(api|ui|ws)/v[0-9]+') +
                            field('path' + i, 'Service path', 'text', '/.*'),
                    )
                    .join('') +
                '<button type="button" id="add">+ Route</button>';
        if (stage === 4)
            content =
                select('scheme', 'Authentication scheme', [
                    ...new Set(['bypass', 'httpBasicPassTicket', 'zoweJwt', 'httpBasic', 'x509', d.scheme]),
                ]) +
                field('applid', 'Application ID (optional)', 'text', '', true) +
                (method && method !== 6
                    ? select('protocol', 'TLS protocol', ['TLSv1.2', 'TLSv1.3']) +
                      select('verify', 'Verify service certificates', ['Yes', 'No'])
                    : '') +
                '<small>Check the scheme supported by the target service.</small>';
        if (stage === 5)
            content =
                range(apiCount)
                    .map(
                        (i) =>
                            field('api' + i, 'API ID ' + (i + 1)) +
                            field('version' + i, 'Version', 'text', '[0-9]+[.][0-9]+[.][0-9]+') +
                            select(
                                'route' + i,
                                'Gateway route',
                                routes().map((r) => r.gatewayUrl),
                            ) +
                            field('swagger' + i, 'OpenAPI URL (optional)', 'text', '', true),
                    )
                    .join('') + '<button type="button" id="add">+ API definition</button>';
        if (stage === 6) {
            const value = config();
            yaml = method === 6 ? JSON.stringify(value, null, 2) : jsyaml.dump(value, { noRefs: true });
            content = `<small>${save ? 'Save to this demo session and refresh to list the service.' : 'Copy the sample for review. Direct saving is unavailable for this configuration.'} Review generated values before deployment.</small>${method === 6 ? '<pre>POST ' + esc(d.discovery.split(',')[0]) + '/apps/' + esc(d.id) + '</pre>' : ''}<pre id="preview">${esc(yaml)}</pre><button type="button" id="copyYaml">Copy ${method === 6 ? 'JSON' : 'YAML'}</button>`;
        }
        showAdminStep(
            stage === 0 ? 'Onboard a new API' : labels[stage],
            `<progress max="7" value="${stage + 1}"></progress>${content}<p role="alert" id="issue"></p>`,
            stage === 6 ? (save ? 'Save in preview' : 'Done') : 'Continue',
            () => {
                collect();
                if (stage === 1 && ['catalog', 'home', 'guide'].includes(d.id))
                    return error('This service ID is reserved by the demo.');
                if (stage === 1 && (!d.title || !d.tile || !d.description))
                    return error('Provide a name, description and tile ID.');
                if (stage === 2) {
                    try {
                        for (const text of [
                            ...range(method ? 1 : instanceCount).map((i) => d['base' + i]),
                            ...(method ? d.discovery.split(',') : []),
                        ]) {
                            const url = new URL(text);
                            if (
                                !['http:', 'https:'].includes(url.protocol) ||
                                url.username ||
                                url.password ||
                                url.search ||
                                url.hash
                            )
                                throw Error();
                        }
                    } catch {
                        return error('Use HTTP or HTTPS addresses without credentials, queries or fragments.');
                    }
                }
                if (stage === 3 && new Set(routes().map((r) => r.gatewayUrl)).size !== routeCount)
                    return error('Each gateway route must be unique.');
                if (stage === 6) {
                    if (!save) return modal.close();
                    if (data.some((row) => row[1] === d.id) && !drafts.has(d.id))
                        return error('This ID belongs to an existing service. Go back and choose a different ID.');
                    function store() {
                        drafts.set(d.id, yaml);
                        showAdminStep(
                            'Definition saved',
                            '<p>Refresh static APIs to display this service in the demo Catalog.</p>',
                            'Refresh static APIs',
                            refreshOptions,
                        );
                        $('#cancel').textContent = 'Close';
                    }
                    if (drafts.has(d.id))
                        return showAdminStep(
                            'Replace definition?',
                            `<p>Overwrite the saved demo definition for ${esc(d.id)}?</p>`,
                            'Replace',
                            store,
                            draw,
                        );
                    return store();
                }
                stage++;
                draw();
            },
            stage
                ? () => {
                      collect();
                      stage--;
                      draw();
                  }
                : null,
            `Step ${stage + 1} of 7 · ${methods[method]}`,
        );
        function error(text) {
            $('#issue').textContent = text;
        }
        if (stage === 0) {
            const picker = $('#method');
            picker.onchange = () => {
                method = picker.selectedIndex;
                $('#methodHelp').textContent =
                    method === 0
                        ? 'Register a service using static YAML.'
                        : method === 6
                          ? 'Prepare a sample Eureka registration request.'
                          : 'Generate a configuration for ' + methods[method] + '.';
            };
            picker.onchange();
            $('#yaml').onchange = async (e) => {
                const file = e.target.files[0];
                if (!file) return;
                const input = e.target;
                $('#next').disabled = true;
                try {
                    const text = await file.text();
                    if (!input.isConnected) return;
                    readConfig(text);
                    imported =
                        'Loaded ' +
                        file.name +
                        '. Verify the method and fields.' +
                        (unresolved
                            ? ' Some placeholders have no value. Review the sample defaults for ID and routes.'
                            : '');
                    draw();
                } catch (err) {
                    if (input.isConnected) {
                        error('Unable to import. ' + err.message);
                        $('#next').disabled = false;
                    }
                }
            };
        }
        if ($('#add')) {
            const count = stage === 2 ? instanceCount : stage === 3 ? routeCount : apiCount;
            if (count > 1)
                $('#add').insertAdjacentHTML('afterend', '<button type="button" id="remove">Remove last</button>');
            function resize(delta) {
                collect();
                if (stage === 2) instanceCount += delta;
                else if (stage === 3) routeCount += delta;
                else apiCount += delta;
                draw();
                modal.scrollTop = modal.scrollHeight;
            }
            $('#add').onclick = () => resize(1);
            if ($('#remove')) $('#remove').onclick = () => resize(-1);
        }
        if ($('#copyYaml'))
            $('#copyYaml').onclick = async () => {
                const button = $('#copyYaml');
                button.textContent = (await copyText(yaml)) ? 'Copied' : 'Select text to copy';
            };
    }
    draw();
}
function applyDrafts() {
    for (const [id, yaml] of drafts) {
        const cfg = jsyaml.load(yaml).services[0];
        const record = [
            esc(cfg.title),
            id,
            cfg.authentication.scheme === 'zoweJwt',
            true,
            [['Sample', 'GET', '/status', 'Read sample status']],
        ];
        const index = data.findIndex((x) => x[1] === id);
        if (index < 0) data.push(record);
        else data[index] = record;
    }
    if (drafts.size && $('#results')) {
        options.failure = 'none';
        resetFilters();
    }
}
