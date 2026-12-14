"""Isolated relay tests. No production hosts or persistent device credentials."""
import asyncio
import os
import sys
import tempfile
import time
import unittest
from pathlib import Path
from unittest.mock import patch

from aiohttp import WSMsgType, WSServerHandshakeError
from aiohttp.test_utils import TestClient, TestServer

# 测试放在 server/tests/ 下，实现包在 server/assist_relay/
sys.path.insert(0, str(Path(__file__).resolve().parent.parent))

from assist_relay import app, config, runtime, turn  # noqa: E402
from assist_relay.session import Pipe  # noqa: E402
from assist_relay.store import Store  # noqa: E402


class RelayTests(unittest.IsolatedAsyncioTestCase):
    async def asyncSetUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        runtime.STORE = Store(self.tmp.name + '/test.db')
        runtime.PAIRS.clear(); runtime.PENDING.clear(); runtime.RATE.fails.clear()
        code, self.h = runtime.STORE.create_pending('Helpee')
        self.c = runtime.STORE.claim(code, 'Helper')['controller']
        self.client = TestClient(TestServer(app.make_app()))
        await self.client.start_server()
        self.sockets = []

    async def asyncTearDown(self):
        for ws in self.sockets:
            await ws.close()
        await self.client.close()
        runtime.STORE.db.close(); self.tmp.cleanup()

    async def ws(self, dev, channel='ctl', protocol=2, sid=17):
        ws = await self.client.ws_connect(f'/assist/ws?ch={channel}&sid={sid}', headers={
            'Authorization': 'Bearer ' + dev['token'], 'X-Assist-Protocol': str(protocol)})
        self.sockets.append(ws)
        return ws

    async def controls(self, hp=2, cp=2):
        h = await self.ws(self.h, protocol=hp); hw = await h.receive_json()
        c = await self.ws(self.c, protocol=cp); cw = await c.receive_json()
        presence = await h.receive_json()
        return h, c, hw, cw, presence

    async def barrier(self, sender, obj):
        await sender.send_json(obj)
        await sender.send_json({'t':'ping', 'ts':10})
        response = await asyncio.wait_for(sender.receive_json(), 2)
        self.assertEqual('pong',response['t'])

    async def assert_silent(self, ws):
        with self.assertRaises(asyncio.TimeoutError):
            await asyncio.wait_for(ws.receive(), .05)

    async def test_welcome_protocol_and_role(self):
        h,c,hw,cw,p = await self.controls()
        self.assertEqual('helpee',hw['self']['role']); self.assertEqual(2,cw['peer']['protocol'])
        self.assertEqual(2,p['protocol']); self.assertTrue(p['online'])

    async def test_rtc_auth_and_signaling(self):
        with self.assertRaises(WSServerHandshakeError) as error:
            await self.client.ws_connect('/assist/turn')
        self.assertEqual(401, error.exception.status)
        h, c, *_ = await self.controls()
        with patch.object(turn, 'turn_credentials', return_value={'user': 'temporary'}) as creds:
            await c.send_json({'t': 'req', 'sid': 18, 'rtc': True})
            self.assertEqual('temporary', (await h.receive_json())['turn']['user'])
            creds.assert_called_once_with(self.h['id'])
        await h.send_json({'t':'rtc','sid':0})
        await self.assert_silent(c)
        await h.send_json({'t':'rtc','sid':18,'payload':'signed'})
        self.assertEqual('signed', (await c.receive_json())['payload'])

    async def test_legacy_connection_and_forwarding(self):
        h,c,*_ = await self.controls(1,1)
        await c.send_json({'t':'req','sid':17})
        self.assertEqual('req',(await h.receive_json())['t'])
        hv = await self.ws(self.h,'video',1,0); cv = await self.ws(self.c,'video',1,0)
        await hv.send_bytes(b'legacy-frame'); self.assertEqual(b'legacy-frame',(await cv.receive()).data)

    async def test_both_end_directions_and_state_sync(self):
        h,c,*_ = await self.controls()
        for sender,receiver,t in [(c,h,'req'),(h,c,'accept'),(h,c,'ready'),(h,c,'end'),(c,h,'ended')]:
            await sender.send_json({'t':t,'sid':17})
            self.assertEqual(t,(await receiver.receive_json())['t'])
        await c.send_json({'t':'state_sync','sid':0,'stage':'IDLE'})
        self.assertEqual(0,(await h.receive_json())['sid'])

    async def test_role_forgery_and_bad_sid_blocked(self):
        h,c,*_ = await self.controls()
        for msg in [{'t':'welcome'}, {'t':'ready','sid':17}, {'t':'req','sid':0}, {'t':'req','sid':True}, {'t':'req','sid':2**64}, {'t':'unknown','sid':17}]:
            await self.barrier(c,msg)
        await self.barrier(h,{'t':'ink','sid':17,'pts':[]})
        await self.assert_silent(h); await self.assert_silent(c)

    async def test_channel_separation(self):
        h,c,*_ = await self.controls()
        hv = await self.ws(self.h,'video'); cv = await self.ws(self.c,'video')
        await hv.send_json({'t':'ready','sid':17}); await c.send_bytes(b'bad-control-frame')
        await cv.send_bytes(b'bad-controller-frame')
        await self.barrier(c,{'t':'ready','sid':17})
        await self.assert_silent(c); await self.assert_silent(h); await self.assert_silent(hv)

    async def test_video_session_isolation(self):
        hv = await self.ws(self.h,'video',sid=17); cv = await self.ws(self.c,'video',sid=18)
        await hv.send_bytes(b'wrong-session'); await self.assert_silent(cv)
        await cv.close(); cv = await self.ws(self.c,'video',sid=17)
        await hv.send_bytes(b'correct'); self.assertEqual(b'correct',(await cv.receive()).data)

    async def test_mixed_version_video_isolation(self):
        hv = await self.ws(self.h,'video',1); cv = await self.ws(self.c,'video',2)
        await hv.send_bytes(b'legacy'); await self.assert_silent(cv)

    async def test_invalid_protocol_and_video_sid(self):
        for protocol,sid in [(3,17),(2,0),(2,-1)]:
            with self.assertRaises(WSServerHandshakeError) as e:
                await self.ws(self.c,'video',protocol,sid)
            self.assertEqual(400,e.exception.status)

    async def test_message_limits(self):
        c = await self.ws(self.c); await c.receive_json()
        await c.send_str('x'*(config.CTL_LIMIT+1)); msg = await c.receive()
        self.assertIn(msg.type,(WSMsgType.CLOSE,WSMsgType.CLOSED)); self.assertEqual(1009,c.close_code)
        h = await self.ws(self.h,'video')
        await h.send_bytes(b'x'*(config.VIDEO_LIMIT+1)); await h.receive(); self.assertEqual(1009,h.close_code)

    async def test_replacement_and_disconnect_clear_slots(self):
        hv = await self.ws(self.h,'video'); pair = runtime.PAIRS[self.h['pair_id']]
        pair.pipe['helpee'].push(b'old',pair.video['helpee'])
        newer = await self.ws(self.h,'video',sid=18)
        await hv.receive(); self.assertEqual(4002,hv.close_code)
        self.assertIsNone(pair.pipe['helpee'].pending)
        await newer.close(); await asyncio.sleep(0)
        self.assertIsNone(pair.pipe['helpee'].pending)

    async def test_idle_pair_gc_cancels_workers(self):
        h = await self.ws(self.h); await h.receive_json(); await h.close(); await asyncio.sleep(.01)
        pair = runtime.PAIRS[self.h['pair_id']]
        pair.disconnected_at = time.monotonic()-61
        await runtime.collect_garbage()
        self.assertNotIn(pair.id,runtime.PAIRS); self.assertTrue(all(t.done() for t in pair.tasks))
        newer = await self.ws(self.h); self.assertEqual('welcome',(await newer.receive_json())['t'])

    async def test_unpair_revokes_both_tokens(self):
        h,c,*_ = await self.controls()
        response = await self.client.post('/assist/unpair',headers={'Authorization':'Bearer '+self.h['token']},json={})
        self.assertEqual(200,response.status)
        self.assertEqual('unpaired',(await h.receive_json())['t'])
        self.assertIsNone(runtime.STORE.by_token(self.c['token']))

    async def test_pair_success(self):
        waiting = await self.client.ws_connect('/assist/pair'); self.sockets.append(waiting)
        code = await waiting.receive_json()
        pending = asyncio.create_task(self.client.post('/assist/pair/claim',json={'code':code['code'],'name':'Test'}))
        done = await waiting.receive_json(); await waiting.close()
        response = await pending
        self.assertEqual('pair_done',done['t']); self.assertEqual(200,response.status)
        self.assertIsNotNone(runtime.STORE.by_token(done['token']))

    async def test_pair_expiry_and_cancel_remove_unclaimed_records(self):
        with patch.object(config,'PAIR_TTL',.02):
            waiting = await self.client.ws_connect('/assist/pair'); self.sockets.append(waiting)
            code = await waiting.receive_json(); dev = runtime.PENDING[code['code']]['dev']
            self.assertEqual('pair_expired',(await waiting.receive_json())['t']); await waiting.close()
            self.assertIsNone(runtime.STORE.by_token(dev['token']))
        waiting = await self.client.ws_connect('/assist/pair'); self.sockets.append(waiting)
        code = await waiting.receive_json(); dev = runtime.PENDING[code['code']]['dev']; await waiting.close(); await asyncio.sleep(.01)
        self.assertIsNone(runtime.STORE.by_token(dev['token']))

    async def test_bad_claim_and_rate_cleanup(self):
        r = await self.client.post('/assist/pair/claim',json={'code':'not-six'}); self.assertEqual(400,r.status)
        r = await self.client.post('/assist/pair/claim',json={'code':'999999'}); self.assertEqual(404,r.status)
        runtime.RATE.fails['old'] = [time.monotonic()-1000]; runtime.RATE.gc(); self.assertNotIn('old',runtime.RATE.fails)

    async def test_store_gc_cleans_expired_device(self):
        code,dev = runtime.STORE.create_pending('expired')
        runtime.STORE.db.execute('UPDATE pair_codes SET expires_at=0 WHERE code=?',(code,)); runtime.STORE.db.commit()
        runtime.STORE.gc(); self.assertIsNone(runtime.STORE.by_token(dev['token']))

    async def test_slow_receiver_drops_deterministically(self):
        pipe = Pipe(); entered = asyncio.Event(); release = asyncio.Event(); frames = []
        class Slow:
            async def send_bytes(self,frame):
                entered.set(); await release.wait(); frames.append(frame); return True
        recv = Slow(); task = asyncio.create_task(pipe.run(lambda sender:recv))
        try:
            pipe.push(b'first'); await entered.wait()
            for i in range(100): pipe.push(bytes([i]))
            release.set(); await asyncio.sleep(.02)
            self.assertEqual([b'first',bytes([99])],frames); self.assertEqual(99,pipe.drop)
        finally:
            task.cancel(); await asyncio.gather(task,return_exceptions=True)

    async def test_turn_secret_cached_until_file_changes(self):
        """凭据每次签发都要用 secret，但不能每次都读盘。"""
        with tempfile.TemporaryDirectory() as tmp:
            path = Path(tmp) / 'turn.conf'
            path.write_text('static-auth-secret=first\n', encoding='utf-8')
            with patch.object(config, 'TURN_CONFIG', path):
                turn._secret_cache.update(mtime=None, secret=None)
                self.assertEqual('first', turn._secret())
                mtime = path.stat().st_mtime
                path.write_text('static-auth-secret=second\n', encoding='utf-8')
                os.utime(path, (mtime, mtime))
                self.assertEqual('first', turn._secret())
                os.utime(path, (mtime + 10, mtime + 10))
                self.assertEqual('second', turn._secret())

    async def test_turn_credentials_none_without_config(self):
        with patch.object(config, 'TURN_CONFIG', Path('/nonexistent/turn.conf')):
            turn._secret_cache.update(mtime=None, secret=None)
            self.assertIsNone(turn.turn_credentials('device'))

if __name__ == '__main__':
    unittest.main()
