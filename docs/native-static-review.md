# User-supplied native archive: static review

## Scope and method

Input: `files.so.zip` supplied by the repository owner on `origin/main` commit `e9d973a`; archive Git blob `211098a3ffaa8cabd821649f44fc10f5baacd716`.
Inspected ELF headers, DT_NEEDED, exported JNI symbols, printable strings and SHA-256 hashes using readelf, strings and Python zipfile. No supplied executable was run or loaded. Extracted binaries and raw output remain in ignored local scratch space, not Android build inputs. This is not a malware clearance or a complete reverse-engineering audit.

All eight files are ELF64 AArch64. Some files named `.so` are executables, not JNI libraries; their filename alone does not determine how to integrate them.

| File | Static evidence | Conclusion / limitation |
|---|---|---|
| libapi-sathu.so | Two exports: Java_com_publicservicessh_sathuvpn_MainDetail_a and _b; public GitHub configuration URL present | Small application-specific JNI component, not evidence of a traffic engine. Returned values/call sites not established. |
| libdns.so | EXEC; Go metadata path www.bamsoftware.com/git/dnstt.git/dnstt-client, Go 1.20.4 | DNS tunnel client evidence, NOT simply a DNS resolver equivalent to pdnsd. |
| libgojni.so | libv2ray V2RayPoint / ProtectedDialer JNI exports, v2fly/v2ray-core/v5 strings, Go 1.25.0 marker | V2Ray-family Go/JNI engine evidence. Does not prove which protocol the WhatsApp profile uses. Different hash from our bundled libgojni. |
| libhysteria.so | PIE; Go metadata github.com/apernet/hysteria/app/cmd, Go 1.19.3 | Hysteria application evidence; not proof of the active UDP service/profile or exact release. |
| libovpncli.so | net.openvpn.openvpn.ovpncliJNI exports | Byte-identical to our arm64 OpenVPN library. |
| libpdnsd.so | SHA-256 comparison | Byte-identical to our arm64 pdnsd binary. |
| libtun2socks.so | PIE; different hash from ours | Needs argument/FD handoff compatibility audit; do not blindly replace. |
| libv2ray.so | PIE, not assumed to be libgojni | Actual purpose needs additional inspection; do not infer solely from filename. |

## SHA-256 inventory

```text
28fd86b80b6f838d2520f9f097c236bbc0602c7f7de91b88598452fa7b4c9b9b  libapi-sathu.so
d3d5f2247331e66b2bddcd12d7800287cc4d244ea3823f493bba08d84e2f97f4  libdns.so
cde95cb6e03f456fe39f9d809bd60284da2e042c01809a351915f6e45dff0459  libgojni.so
b2dd7d82ff8fd0dd596f68f8c87a3400b49eab2237232af38f4efc2e109e28a1  libhysteria.so
e70c9c2a77a7ab400cc6a6b3981fa37deb409a82df5cc937a176b1656e78e271  libovpncli.so
e5e7cfa0488a1a9faf93a294c865f3ece1675183aa03f1c36cc16c390992c43c  libpdnsd.so
eb0ccd140a73c1ea997364f35a7d9a94aec50d42be0deda8713912517fec4647  libtun2socks.so
0a4f55221fce660527afbcc07ff93a34f4df61b903967595a92a48ada13e21a4  libv2ray.so
```

## Configuration clue

A printable URL in libapi-sathu points to the public GitHub repository `Anurak2534/ohmvpn`, path `newsathu.json`. GitHub Contents API returned a 69,017-byte file, blob `a1c22b8389f8cb6765c8351dd839e5583fd6441f` during inspection. The retrieved bytes were not parseable as plain JSON. No decryption, use of embedded opaque constants, credential extraction, endpoint login or copying into our catalog was performed. Availability does not establish permission to reuse accounts or redistribution rights.

## What this changes

The other app bundles more than one tunnel family; the screenshots do not establish its active WhatsApp route. At least two lower-level binaries match ours exactly, so a blanket claim that all existing native components are broken is unsupported. Conversely, matching binaries does not prove our configuration, TUN FD handoff, DNS forwarding or lifecycle is correct.

Next useful evidence is an authorized export or our own no-GMS device report showing the failure phase. Keep native engine replacement separate from configuration and carrier-entitlement testing. Audit upstream source, license, wrapper signatures, socket protection and reproducibility before adopting any new engine. No provided native binary has been added to the APK by this review.
