// Run with Node to rebuild the offline preview libraries from the Catalog installation.
const fs = require('node:fs'),
    path = require('node:path');
const local = require('node:module').createRequire(
    path.resolve(__dirname, '../../api-catalog-ui/frontend/package.json'),
);
const parse = local('@babel/parser').parse,
    print = local('@babel/generator').default;
const modules = new Map();
function load(file) {
    if (modules.has(file)) return modules.get(file).id;
    const mod = { id: modules.size };
    modules.set(file, mod);
    const src = fs.readFileSync(file, 'utf8').replace(/require\(['"]([^'"]+)['"]\)/g, (_, name) => {
        if (!name.startsWith('.')) throw Error(name);
        return 'get(' + load(require.resolve(path.resolve(path.dirname(file), name))) + ')';
    });
    mod.code = '(exports,get)=>{' + print(parse(src), { minified: true, comments: false }).code + '}';
    return mod.id;
}
const ids = ['graphql/graphql', 'graphql/utilities/buildASTSchema'].map((name) => load(local.resolve(name)));
const read = (name) =>
    fs.readFileSync(
        path.resolve(path.dirname(local.resolve(name.split('/')[0])), name.slice(name.indexOf('/') + 1)),
        'utf8',
    );
fs.writeFileSync(
    path.join(__dirname, 'libraries.js'),
    '/* GraphQL.js\n' +
        read('graphql/LICENSE') +
        '\njs-yaml\n' +
        read('js-yaml/LICENSE') +
        '*/\n' +
        read('js-yaml/dist/js-yaml.min.js').split('//# sourceMappingURL')[0] +
        '\n;const graphLib=(()=>{const process={env:{NODE_ENV:"production"}},cache=[],mods=[' +
        [...modules.values()].map((m) => m.code).join(',\n') +
        '];function get(id){if(!cache[id])mods[id](cache[id]={},get);return cache[id]}return {...get(' +
        ids[0] +
        '),...get(' +
        ids[1] +
        ')}})()',
);

// An optional output path produces a portable, offline HTML file.
if (process.argv[2]) {
    const source = (file) => fs.readFileSync(path.join(__dirname, file), 'utf8');
    const html = source('api-ml.html')
        .replace(
            '<link rel="stylesheet" href="preview.css" />',
            () => '<style>' + source('preview.css') + '</style>',
        )
        .replace(
            /<script src="([\w-]+\.js)"><\/script>/g,
            (_, file) => '<script>' + source(file).replace(/<\/script/gi, '<\\/script') + '</script>',
        );
    fs.writeFileSync(process.argv[2], html);
}
