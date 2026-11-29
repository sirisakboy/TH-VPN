# Exact True host / SIM-label / configured-server pairing

## Provenance and limitations

`CarrierHostCatalog.trueIdScreenshotHosts` transcribes the 29 distinct hostnames in the user's three supported-link screenshots, including `www.trueid.net`, `trueid.net`, `ttid.co` and `trueid.onelink.me`. These strings are exact, separate candidates: do not remove/add `www.`, follow a redirect to rewrite them, or substitute a parent domain. A supported-link screen is NOT a carrier zero-rating whitelist or proof of VPN compatibility.

WhatsApp and Twitter candidates are explicitly unverified service hostnames, not a claimed carrier whitelist. WhatsApp is not Viber. The user's stated 64 Kbps / 10 baht monthly and WhatsApp/Twitter 6/21/54 baht prices are labeled **user-reported, not carrier-verified**. No new USSD enrollment code is invented. Confirm eligibility, tax, recurring terms and exact package name on the real SIM. Reference official channel: https://www.true.th/ . The official general USSD page reviewed (`https://www.true.th/help/general/prepaid-ussd-ivr`) describes a different 64 Kbps backup package with different prices; it does not establish the user's offer. Old VDO/Viber entries are removed from the recommended SIM-promo list, but their legacy tweak profiles remain available for comparison/import compatibility.

SIM entitlement is not a VPN username/password. A working account/UUID/password and compatible upstream endpoint remain necessary. Public feeds and the supplied screenshot do not reveal valid private accounts. Do not infer free data, a no-promo entitlement or universal higher speed from a passing VPN speed test.

## Behaviour

Enable **Settings → จับคู่โปรซิม × Host/SNI × เซิร์ฟเวอร์/พอร์ต** after reviewing the data-use consent. Disabled by default. It applies to TrueID, True NoPro, True 64 Kbps, True WhatsApp and True Twitter. Other tweaks keep ordinary same-name route scanning.

Choose a local manual label SIM 1 / SIM 2 / eSIM and select the corresponding data SIM in Android. The app neither reads IMSI/phone numbers, detects package enrollment nor switches SIM slots. The label is only a user-provided cache namespace. Turn off Wi-Fi. Before pairing, the active default network must be cellular and not a pre-existing VPN. After a probe, Android's active network capabilities must still expose a cellular transport and no Wi-Fi. A device that cannot expose that context fails conservatively rather than saving a possibly Wi-Fi-tested SIM pairing. This is not an assertion that its SIM is unusable.

The finite plan uses at most 8 configured compatible servers and 64 distinct attempts. It retains the imported host, port, path, account/UUID/password, protocol, Reality key etc. Ports are ONLY those already configured/imported; there is no arbitrary port scan or credential guessing. Reality, Shadowsocks, OpenVPN and incompatible transports are excluded from this Host/SNI pairing plan (ordinary route scanning still handles these separately).

Try the cached host/server for this manual SIM label + promo ID first, rechecking a complete real HTTPS download. Then baseline file-derived Host/SNI combinations, the old mixed TrueID SNI `trueid.net` / Host `cms.dmpcdn.com`, and exact catalog hosts are tried. Cover all catalog names across the selected nodes before filling the remaining budget; the cap is NOT the full Cartesian product of every host and every server. Selecting another server/importing accounts permits another bounded plan. The user may cancel using Disconnect. Enabling/disabling takes effect on the next Connect.

For each attempt the old engine is stopped, the candidate starts and the existing 1 MiB HTTPS probe runs through its proxy/VPN network. A native running flag, open TCP port, successful DNS response, HTTP redirect or ping is insufficient. Only a complete download strictly **greater than 1 Mbps** passes; no direct-internet download fallback or per-node speed estimation is used. A 64 Kbps package alone is below the threshold and may never yield a passing pair.

Worst-case sample body is 64 MiB per run, plus handshake, protocol and any other background application traffic. Data charges can apply. Speed-test endpoint blocking, background use or conservative network detection can cause false negatives. This does not establish that a promo is free or that Host/SNI caused the observed speed.

Successful pairs store only server ID and exact candidate host in app-private preferences under the chosen SIM label and promo ID. They are never considered valid without another speed test. An unreviewed cached hostname is not added to the plan. Credentials remain in the existing server configuration; the matcher does not renew expired accounts. Opt-in diagnostics hash the effective pairing (including candidate SNI/Host) rather than uploading hostnames, SIM labels or credentials.

## Automated and device verification

`CarrierPairingTest` covers screenshot spelling/uniqueness, preserving www and non-www, simultaneous legacy payload replacement without duplicate www, bounded coverage, remembered-pair ordering, Reality exclusion, unchanged account/port/path, rejecting header injection and unreviewed cached hosts, exact Xray TLS/WS output, and separate WhatsApp/Twitter user-reported prices without invented USSD.

Device validation remains required: each real eligible SIM/package, Wi-Fi disabled, wrong/manual SIM label, network switching, stale accounts, endpoint blocking, cancellation mid-attempt, and observed billing/quotas. Tests on a build server cannot confirm live True carrier entitlements.

## WhatsApp screenshot evidence
The user supplied `Screenshot_2026-11-29-08-51-37-75.jpg`, showing exactly nine supported links:
`api.whatsapp.com`, `b.whatsapp.com`, `www.whatsapp.com`, `event.whatsapp.com`,
`call.whatsapp.com`, `wa.me`, `v.whatsapp.com`, `whatsapp.com`, `chat.whatsapp.com`.
The WhatsApp pairing catalog now preserves those exact entries separately from TrueID;
`web.whatsapp.com` was removed because it was not in this screenshot.
This is evidence of the displayed link catalog only, not server TLS compatibility,
carrier zero-rating, or the other app's actual tunnel configuration.
The user reports the other app works with their WhatsApp daily package at roughly
4–15 Mbps; this has not been independently measured. Their SMS states 5 THB/day,
while the other app's instructions state 6 THB/day. Do not infer tax or enrollment codes.
