import asyncio, sys, aiohttp, uuid, time
sys.path.insert(0,r'/data/data/com.termux/files/usr/lib/python3.14/site-packages')
from edge_tts import drm
from edge_tts.constants import WSS_URL, SEC_MS_GEC_VERSION
from edge_tts.communicate import date_to_string

async def run(fmt):
    url=(f"{WSS_URL}&ConnectionId={uuid.uuid4().hex}&Sec-MS-GEC={drm.DRM.generate_sec_ms_gec()}"
         f"&Sec-MS-GEC-Version={SEC_MS_GEC_VERSION}")
    hdr=drm.DRM.headers_with_muid(dict(WSS_HEADERS_DICT))
    async with aiohttp.ClientSession() as s:
        async with s.ws_connect(url, compress=15, headers=hdr, timeout=aiohttp.ClientWSTimeout(ws_close=30)) as ws:
            ts=date_to_string()
            await ws.send_str(f"X-Timestamp:{ts}\r\nContent-Type:application/json; charset=utf-8\r\nPath:speech.config\r\n\r\n"
                '{"context":{"synthesis":{"audio":{"metadataoptions":{"sentenceBoundaryEnabled":"false","wordBoundaryEnabled":"false"},'
                f'"outputFormat":"{fmt}"'
                '}}}}\r\n')
            ssml=("<speak version='1.0' xmlns='http://www.w3.org/2001/10/synthesis' xml:lang='en-US'><voice name='en-US-RogerNeural'>"
                  "<prosody pitch='+0Hz' rate='-2%' volume='+0%'>Baby, I just left the office.</prosody></voice></speak>")
            await ws.send_str(f"X-RequestId:{uuid.uuid4().hex}\r\nContent-Type:application/ssml+xml\r\nX-Timestamp:{ts}Z\r\nPath:ssml\r\n\r\n{ssml}")
            nbytes=0; t0=time.time()
            while time.time()-t0 < 12:
                m = await ws.receive(timeout=12)
                if m.type==aiohttp.WSMsgType.TEXT:
                    p = m.data.split("\r\n")[0:4]
                    print("TEXT", m.data[:60].replace("\r\n"," | "))
                    if "turn.end" in m.data: break
                elif m.type==aiohttp.WSMsgType.BINARY:
                    nbytes += len(m.data); print("BIN", len(m.data), m.data[2:2+80])
                else:
                    print("OTHER", m.type); break
            print(fmt, "-> bytes", nbytes)
from edge_tts.constants import WSS_HEADERS as WSS_HEADERS_DICT
for fmt in sys.argv[1:]:
    try: asyncio.run(run(fmt))
    except Exception as e: print(fmt, "ERR", repr(e)[:200])
