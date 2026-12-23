import js from "@eslint/js";
import globals from "globals";
import tsParser from "@typescript-eslint/parser";
import tsPlugin from "@typescript-eslint/eslint-plugin";
import jestPlugin from "eslint-plugin-jest";
import licenseHeader from "eslint-plugin-license-header";
import unusedImports from "eslint-plugin-unused-imports";

export default [
    {
        ignores: ["**/*.js", "**/*.d.ts", "lib/**", "node_modules/**", "tools/**", "build/**", "docs/**"]
    },
    js.configs.recommended,
    ...tsPlugin.configs["flat/recommended"],
    {
        files: ["**/*.ts"],
        languageOptions: {
            parser: tsParser,
            ecmaVersion: 2021,
            sourceType: "module",
            globals: {...globals.es2021, ...globals.node}
        },
        linterOptions: {
            reportUnusedDisableDirectives: "off"
        },
        plugins: {
            "license-header": licenseHeader,
            "unused-imports": unusedImports
        },
        rules: {
            "license-header/header": ["error", "LICENSE_HEADER"],
            "max-len": ["warn", 150],
            "no-console": "error",
            "no-multiple-empty-lines": "warn",
            "no-trailing-spaces": "warn",
            "comma-dangle": ["warn", "only-multiline"],
            "@typescript-eslint/explicit-module-boundary-types": "off",
            "indent": ["warn", 4, {"SwitchCase": 1}],
            "@typescript-eslint/no-explicit-any": "off",
            "@typescript-eslint/no-inferrable-types": "off",
            "@typescript-eslint/no-magic-numbers": ["warn", {
                "ignore": [-1, 0, 1, 2],
                "ignoreDefaultValues": true,
                "ignoreReadonlyClassProperties": true
            }],
            "@typescript-eslint/no-unused-vars": "off",
            "@typescript-eslint/no-var-requires": "off",
            "@typescript-eslint/no-require-imports": "off",
            "semi": "warn",
            "unused-imports/no-unused-imports": "warn",
            "unused-imports/no-unused-vars": ["warn", {
                "args": "none"
            }]
        }
    },
    {
        ...jestPlugin.configs["flat/recommended"],
        files: ["**/__tests__/**/*.ts"],
        rules: {
            ...jestPlugin.configs["flat/recommended"].rules,
            "@typescript-eslint/no-magic-numbers": "off",
            "jest/expect-expect": ["warn", {
                "assertFunctionNames": ["expect*", "**.*expect*"]
            }],
            "jest/no-conditional-expect": "off",
            "jest/no-standalone-expect": "off",
            "unused-imports/no-unused-vars": "off"
        }
    }
];
