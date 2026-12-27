import re
domains=set()
for path in ['/tmp/adaway.txt','/tmp/stevenblack.txt']:
    for line in open(path, encoding='utf-8', errors='ignore'):
        line=line.strip()
        if not line or line.startswith('#'): continue
        parts=line.split()
        if len(parts)>=2 and parts[0] in ('127.0.0.1','0.0.0.0'):
            d=parts[1].lower().strip('.')
            if '.' in d and re.fullmatch(r'[a-z0-9._-]+', d):
                domains.add(d)
extra="""doubleclick.net googlesyndication.com googleadservices.com adservice.google.com
pagead2.googlesyndication.com applovin.com applvn.com unityads.unity3d.com
ads.unity3d.com ironsrc.com supersonicads.com vungle.com adcolony.com
chartboost.com inmobi.com mintegral.com pangleglobal.com tapjoy.com fyber.com
digitalturbine.com smaato.net inner-active.mobi admost.com bidmachine.io
aarki.net liftoff.io amazon-adsystem.com ads.yahoo.com criteo.com criteo.net
taboola.com outbrain.com revcontent.com mgid.com adnxs.com rubiconproject.com
pubmatic.com openx.net smartadserver.com teads.tv sharethrough.com triplelift.com
casalemedia.com 33across.com gumgum.com media.net lijit.com sovrn.com seedtag.com
yieldmo.com an.facebook.com ads.facebook.com connect.facebook.net ads.instagram.com
adform.net adroll.com adsrvr.org bidswitch.net bluekai.com crwdcntrl.net demdex.net
krxd.net rlcdn.com scorecardresearch.com quantserve.com moatads.com
adsafeprotected.com doubleverify.com integralads.com admarvel.com mobfox.com
startapp.com startappservice.com adcash.com propellerads.com popads.net popcash.net
exoclick.com juicyads.com trafficjunky.com adskeeper.com dable.io logly.co.jp
smartnews-ads.com newsbreak.com taboola.com zergnet.com content.ad
infolinks.com vibrantmedia.com kontera.com chitika.com bidvertiser.com
clicksor.com adf.ly ouo.io shorte.st shrinkearn.com exe.io
yandexadexchange.net adfox.ru mail.ru-ads.com adriver.ru
line-ads.com ads.line.me kakao-ads.com tiktok-ads.com ads.tiktok.com
snapads.com ads.snapchat.com pinterest-ads.com ads.pinterest.com
twitter-ads.com ads.twitter.com ads.x.com linkedin-ads.com ads.linkedin.com
spotify-ads.com ads.spotify.com twitch-ads.com amazon-ads.com
"""
domains.update(extra.split())
# remove locals / essentials that must never be blocked wholesale
for d in ['localhost','localhost.localdomain','broadcasthost','local','ip6-localhost','ip6-loopback']:
    domains.discard(d)
domains={d for d in domains if not d.endswith('.local') and not d.endswith('.lan')}
with open('/home/hatch/workspace/noads-app/assets/blocklist.txt','w') as f:
    for d in sorted(domains):
        f.write(d+'\n')
print(len(domains))
for probe in ['googleads.g.doubleclick.net','pagead2.googlesyndication.com','ads.applovin.com','graph.facebook.com','www.google.com','youtube.com','an.facebook.com','config.unityads.unity3d.com','example.com']:
    d=probe; hit=None
    while '.' in d:
        if d in domains: hit=d; break
        d=d.split('.',1)[1]
    print(probe, 'BLOCKED via', hit)
