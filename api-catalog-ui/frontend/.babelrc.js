const base = require('../../.babelrc.json');

module.exports = {
    ...base,
    env: {
        test: {
            presets: [
                ['@babel/preset-env', { targets: { node: 'current' } }],
                ['@babel/preset-react', { runtime: 'automatic' }],
                ['@babel/preset-typescript', { isTSX: true, allExtensions: true }],
            ],
            plugins: ['babel-plugin-transform-vite-meta-env'],
        },
    },
};
