# NoAds

A small Android ad blocker that blocks ads **inside apps**, phone-wide — not
just in the browser. No root needed.

## Download

Grab `NoAds.apk` from the [Releases](../../releases) page, install it (allow
installs from your browser/files app when Android asks), open NoAds, and tap
**Start blocking**. Android will ask for VPN permission — that's how it works,
see below.

## How it works

NoAds uses Android's VPN slot, but **only for DNS lookups** — the "phone book"
apps use to find ad servers. Only packets addressed to the DNS servers enter
the tunnel; your normal app traffic never does, and nothing is collected or
sent to any server of ours.

- Lookups for ~86,000 known ad and tracking domains get a `0.0.0.0` answer, so
  the ad never loads.
- Everything else is forwarded to Cloudflare DNS (`1.1.1.1`, fallback
  `8.8.8.8`).
- The app shows a running count of blocked ad lookups.

The block list (`assets/blocklist.txt`) merges the
[AdAway](https://github.com/AdAway/adaway.github.io) mobile ad list and the
[StevenBlack hosts](https://github.com/StevenBlack/hosts) list, plus extra
in-app ad SDK domains (AppLovin, Unity Ads, ironSource, AdColony, Vungle,
Chartboost, InMobi, Mintegral, Tapjoy, and similar).

## Limits

- Ads inside YouTube, Facebook, and Instagram come from the same servers as
  their videos and posts, so no DNS blocker can remove those.
- Private DNS (Settings → Network → Private DNS) and Chrome's Secure DNS
  bypass the blocker. Turn them off if ads still show.
- Only one VPN can run at a time, so NoAds replaces any other VPN while on.
- If an app or login breaks, tap **Stop**, use the app, then start again.
- To keep it running, set NoAds battery usage to Unrestricted
  (Settings → Apps → NoAds → Battery).

## Building

No Gradle. With JDK 17 and Android SDK (platform 34, build-tools 34.0.0):

```sh
export NOADS_KEYSTORE_PASS=your-password
./build.sh
```

This produces `build/NoAds.apk`. Keep the generated `noads.keystore` safe —
Android only installs an update over the old version if it's signed with the
same key.

Requires Android 8.0 (API 26) or newer.
