# Frozen reference launcher for the config parity test

These files are a byte-for-byte copy of the #5166 reference launcher at commit
`861094c1717dba3ab632d72e37c072e756a0579e`:

| File | Source path at `861094c17` | SHA-256 |
|---|---|---|
| `start.sh` | `apiml-package/src/main/resources/bin/start.sh` | `ae83bac1affb4e7cfa6586856fb83fdcb53cb3cb50bf8aaefb45fcf5eb4d1dd5` |
| `apiml-common-scripts.sh` | `scripts/apiml-common-scripts.sh` | `a26515b94dd2610e5c869c51fd828fc0eff3f98db3e4798dda444ce4107e7d59` |
| `parse_jvm_args.sh` | `scripts/parse_jvm_args.sh` | `e1ef2c555587bf97f4819556bde76f65388310e852790c1596c0cc1465f9ea9b` |

**Never edit these files.** They are the reference behaviour the parity test compares
the Java derivations against; `ZoweYamlConfigParityTest` verifies the checksums above.
Any change to the live launcher belongs in `apiml-package/src/main/resources/bin/start.sh`
and `scripts/`, not here.
