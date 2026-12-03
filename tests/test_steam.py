"""Run against the packaged Spring Boot server with a local Steam fixture."""
from collections import Counter
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from http.cookiejar import CookieJar
import json
import os
from pathlib import Path
import socket
import subprocess
import tempfile
import threading
import time
import unittest
from urllib.error import HTTPError, URLError
from urllib.parse import parse_qs, urlsplit
from urllib.request import HTTPCookieProcessor, Request, build_opener, urlopen

JAR = Path(__file__).resolve().parents[1] / 'target/achievementhub-web-0.1.0.jar'


class SteamHandler(BaseHTTPRequestHandler):
    def do_GET(self):
        uri = urlsplit(self.path)
        query = parse_qs(uri.query)
        self.server.calls[uri.path] += 1
        status, data = self.reply(uri.path, query)
        self.send_response(status)
        self.send_header('Content-Type', 'application/json')
        self.end_headers()
        self.wfile.write(json.dumps(data).encode())

    def reply(self, path, query):
        if path.startswith(('/ISteamUserStats/', '/IPlayerService/')):
            if 'GetGlobal' not in path and self.headers.get('x-webapi-key') != 'fixture-only':
                return 403, {}
            mode = self.server.mode
            if 'GetSchema' in path:
                rows = [] if mode == 'empty' else [
                    {'name': key, 'displayName': 'Name ' + key, 'description': 'Desc',
                     'icon': 'unlocked.png', 'icongray': 'locked.png'} for key in ['A', 'B']]
                return 200, {'game': {'gameName': 'Example', 'availableGameStats': {'achievements': rows}}}
            if 'GetGlobal' in path:
                return 200, {'achievementpercentages': {'achievements': [{'name': 'B', 'percent': '12.5'}]}}
            if 'GetRecentlyPlayed' in path:
                return 200, {'response': {'games': self.server.recent}}
            if 'GetOwned' in path:
                if query.get('include_played_free_games') != ['1']:
                    return 400, {}

                owned = {'game_count': len(self.server.owned), 'games': self.server.owned}
                if mode == 'private':
                    owned = {}
                if mode == 'unowned':
                    owned = {'game_count': 0, 'games': []}
                return 200, {'response': owned}
            if mode == 'limited':
                return 429, {}
            if mode in ('private', 'unowned'):
                return 400, {}
            rows = [{'apiname': 'B', 'achieved': 0, 'unlocktime': 0},
                    {'apiname': 'A', 'achieved': 1, 'unlocktime': 1700000000}]
            return 200, {'playerstats': {'success': True, 'achievements': rows}}
        if path.startswith('/ISteamUser/'):
            if self.headers.get('x-webapi-key') != 'fixture-only' or 'key' in query:
                return 403, {}
            if 'ResolveVanityURL' in path:
                return 200, {'response': {'success': 1, 'steamid': '76561198000000001'}}
            return 200, {'response': {'players': [{'steamid': query['steamids'][0]}]}}
        if path == '/api/storesearch/':
            items = [{'id': i, 'type': 'app', 'name': 'Same title', 'tiny_image': 'https://example.com/art'}
                     for i in [10, 20, 20]]
            items.append({'id': 5, 'type': 'bundle', 'name': 'Bundle'})
            return 200, {'items': items}
        if path == '/api/appdetails':
            app = query['appids'][0]
            data = {'name': 'Same title', 'type': 'dlc', 'fullgame': {'name': 'Parent game'},
                    'developers': ['Studio'], 'header_image': 'https://example.com/header',
                    'capsule_image': 'https://example.com/capsule'}
            return 200, {app: {'success': True, 'data': data}}
        return 404, {}

    def log_message(self, *args):
        pass


class Features(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.steam = ThreadingHTTPServer(('127.0.0.1', 0), SteamHandler)
        self.steam.calls = Counter()
        self.steam.owned = []
        self.steam.recent = []
        self.steam.mode = 'ok'
        threading.Thread(target=self.steam.serve_forever, daemon=True).start()
        self.addCleanup(self.steam.server_close)
        self.addCleanup(self.steam.shutdown)
        with socket.socket() as sock:
            sock.bind(('127.0.0.1', 0))
            self.port = sock.getsockname()[1]
        self.key = 'fixture-only'
        self.start()

    def start(self, visitor=False):
        url = f'http://127.0.0.1:{self.steam.server_port}'
        self.proc = subprocess.Popen(
            ['java', '-jar', str(JAR), f'--server.port={self.port}',
             f'--achievementhub.store={url}', f'--achievementhub.api={url}',
             f'--achievementhub.visitor-mode={str(visitor).lower()}'],
            env={**os.environ, 'STEAM_API_KEY': self.key},
            cwd=self.tmp.name, stdout=subprocess.DEVNULL)
        def stop_process(process=self.proc):
            if process.poll() is None:
                process.terminate()
                process.wait(timeout=15)
        self.addCleanup(stop_process)
        for _ in range(150):
            if self.proc.poll() is not None:
                self.fail('Backend exited during startup.')
            try:
                if self.call('/games')[0] == 200:
                    return
            except URLError:
                pass
            time.sleep(.1)
        self.fail('Backend did not start.')

    def stop(self):
        self.proc.terminate()
        self.proc.wait(timeout=15)

    def call(self, path, body=None, method=None, opener=urlopen):
        req = Request(f'http://127.0.0.1:{self.port}/api{path}',
                      data=json.dumps(body).encode() if body is not None else None,
                      method=method, headers={'Content-Type': 'application/json'})
        try:
            response = opener(req, timeout=12)
        except HTTPError as error:
            response = error
        with response:
            raw = response.read()
            return response.status, json.loads(raw) if raw else None

    def add_match(self):
        hit = self.call('/search?q=test')[1][0]
        return self.call('/games', {'choice': hit['choice']})[1]['id']

    def link_account(self, account='76561198000000001'):
        status, value = self.call('/account', {'profile': account}, 'PUT')
        self.assertEqual(status, 200, value)

    def test_browser_library_restore(self):
        self.stop()
        self.start(visitor=True)
        browser = build_opener(HTTPCookieProcessor(CookieJar()))
        def call(path, body=None, method=None):
            return self.call(path, body, method, browser.open)

        self.assertTrue(call('/account')[1]['restoreBrowserLibrary'])
        self.assertEqual(call('/browser-library', [], 'PUT')[0], 204)
        settings = {'epic': True, 'completed': 3, 'total': 8}
        manual = call('/games', {'title': 'Epic game', 'settings': settings})[1]
        checklist = [{'name': 'First win', 'unlocked': True}]
        path = '/games/' + manual['id']
        call(path + '/achievements', checklist, 'PUT')
        hits = call('/search?q=test')[1]
        steam_pick = call('/games', {'choice': hits[0]['choice']})[1]
        self.steam.owned = [{'appid': 77, 'name': 'Automatically imported'}]
        self.assertEqual(call('/account', {'profile': '76561198000000001'}, 'PUT')[0], 200)
        call('/games/import-profile', [{'appId': 88, 'title': 'Profile pick'}])
        saved = call('/browser-library')[1]
        self.assertEqual([game['title'] for game in saved], ['Epic game', steam_pick['title'], 'Profile pick'])
        self.assertEqual(saved[0]['checklist'], checklist)

        self.stop()
        self.start(visitor=True)
        self.assertEqual(call('/browser-library')[0], 409)
        self.assertEqual(call('/browser-library', saved, 'PUT')[0], 204)
        self.assertEqual(call('/browser-library', saved, 'PUT')[0], 204)
        self.assertEqual(call('/games/' + manual['id'])[1]['settings'], settings)
        self.assertEqual(call('/browser-library')[1], saved)
        self.assertIsNone(call('/account')[1]['steamId'])
        self.assertEqual(call(path, method='DELETE')[0], 204)
        self.assertEqual(len(call('/browser-library')[1]), 2)

    def test_visitor_sessions(self):
        self.call('/games', {'title': 'Personal local game'})
        self.stop()
        self.start(visitor=True)
        a = build_opener(HTTPCookieProcessor(CookieJar()))
        b = build_opener(HTTPCookieProcessor(CookieJar()))
        profile = {'profile': '76561198000000001'}
        for browser in (a, b):
            code, account = self.call('/account', profile, 'PUT', browser.open)
            self.assertEqual(code, 200)
            self.assertTrue(account['visitorMode'])
            self.assertEqual(self.call('/games', opener=browser.open)[1], [])
        status, game = self.call('/games', {'title': 'Visitor game', 'settings': {'epic': True}}, opener=a.open)
        self.assertEqual(status, 200)
        path = '/games/' + game['id']
        self.assertEqual(self.call(path, opener=a.open)[1]['title'], 'Visitor game')
        self.assertEqual(self.call(path, opener=b.open)[0], 404)
        self.assertEqual(self.call(path, method='DELETE', opener=b.open)[0], 404)
        self.assertEqual(self.call('/games', opener=b.open)[1], [])
        self.stop()
        self.start()
        self.assertEqual([game['title'] for game in self.call('/games')[1]], ['Personal local game'])

    def test_saved_profile_import(self):
        path = '/games/import-profile'
        game = {'appId': 987, 'title': 'Profile-only game'}
        self.assertEqual(self.call(path, [game])[0], 409)
        self.link_account()
        self.assertEqual(self.call(path, [{'appId': -1, 'title': 'Invalid'}])[0], 400)
        self.assertEqual(self.call(path, [game, game]), (200, {'added': 1}))
        self.assertEqual(self.call(path, [game]), (200, {'added': 0}))
        matches = self.call('/games')[1]
        self.assertEqual([row['title'] for row in matches], ['Profile-only game'])
        self.call('/sync', {})
        self.assertEqual(self.call('/games')[1][0]['completion'], 50.0)

    def test_library_import(self):
        manual = self.call('/games', {'title': 'Offline'})[1]
        tracked = self.add_match()
        self.steam.owned = [{'appid': 10, 'name': 'Existing'}, {'appid': 42, 'name': 'Unplayed'}]
        self.steam.recent = [{'appid': 42, 'name': 'Unplayed'}, {'appid': 53, 'name': 'Played'}]
        self.link_account()
        before = self.call('/games')[1]
        self.assertEqual([game['title'] for game in before], ['Offline', 'Same title', 'Unplayed', 'Played'])
        self.steam.owned.append({'appid': 64, 'name': 'New purchase'})
        self.assertEqual(self.call('/sync', {})[0], 200)
        after = self.call('/games')[1]
        self.assertEqual([g['id'] for g in after[:-1]], [g['id'] for g in before])
        self.assertEqual(after[-1]['title'], 'New purchase')
        self.stop()
        self.start()
        self.assertEqual(len(self.call('/games')[1]), 5)
        self.call('/account', method='DELETE')
        self.assertEqual([g['id'] for g in self.call('/games')[1]], [manual['id'], tracked])

    def test_sync(self):
        self.steam.owned = [{'appid': 10, 'name': 'Same title', 'img_icon_url': 'a' * 40}]
        game_id = self.add_match()
        path = '/games/' + game_id
        self.assertEqual(self.call(path + '/catalog')[1][1]['globalPercent'], 12.5)
        self.link_account()
        game = self.call(path)[1]
        self.assertEqual(game['completion'], 50.0)
        self.assertTrue(game['lastSync'])
        earned, locked = game['achievements']
        self.assertTrue(earned['unlocked'])
        self.assertEqual(earned['unlockedAt'], '2023-11-14T22:13:20Z')
        self.assertIsNone(locked['unlockedAt'])
        self.assertEqual(locked['definition']['globalPercent'], 12.5)
        self.assertIn('a' * 40, game['metadata']['artwork'][-2])
        player = '/ISteamUserStats/GetPlayerAchievements/v1/'
        self.assertEqual(self.steam.calls[player], 1)
        self.steam.mode = 'limited'
        first = self.call('/sync', {})[1][0]
        self.assertFalse(first['success'])
        self.assertIn('rate limiting', first['message'])
        self.call('/sync', {})
        self.assertEqual(self.steam.calls[player], 2)
        stale = self.call(path)[1]
        self.assertEqual(stale['achievements'], game['achievements'])
        self.assertEqual(stale['lastSync'], game['lastSync'])
        self.call('/account', method='DELETE')
        self.assertIsNone(self.call(path)[1]['completion'])

    def test_private_unowned_and_empty(self):
        self.link_account()
        self.steam.mode = 'private'
        game_id = self.add_match()
        self.assertIn('Game details to Public', self.call('/games/' + game_id)[1]['syncError'])
        self.steam.mode = 'unowned'
        self.link_account('76561198000000002')
        self.assertIn('visible owned games', self.call('/games/' + game_id)[1]['syncError'])
        self.steam.mode = 'empty'
        # Reboot to expire the fixture schema cache.
        self.stop()
        self.start()
        self.call('/sync', {})
        game = self.call('/games/' + game_id)[1]
        self.assertEqual(game['completion'], 0.0)
        self.assertEqual(game['achievements'], [])

    def test_automatic_restart_and_account_switch(self):
        self.link_account()
        game_id = self.add_match()
        path = '/games/' + game_id
        self.assertEqual(self.call(path)[1]['completion'], 50)
        self.stop()
        saved_file = Path(self.tmp.name) / 'data/library.json'
        saved = json.loads(saved_file.read_text())
        # Age the last attempt so the startup scheduler must perform a fresh request.
        saved['games'][0]['attemptedAt'] = '2020-01-01T00:00:00Z'
        saved_file.write_text(json.dumps(saved))
        player = '/ISteamUserStats/GetPlayerAchievements/v1/'
        count = self.steam.calls[player]
        self.start()
        for _ in range(100):
            if self.steam.calls[player] > count:
                break
            time.sleep(.05)
        self.assertGreater(self.steam.calls[player], count)
        self.steam.mode = 'unowned'
        self.link_account('76561198000000002')
        detail = self.call(path)[1]
        self.assertIsNone(detail['achievements'])
        self.assertIsNone(detail['lastSync'])
        self.assertIn('owned games', detail['syncError'])

    def test_missing_key(self):
        self.stop()
        self.key = ''
        self.start()
        self.assertEqual(self.call('/games', {'title': 'Offline'})[0], 200)
        game_id = self.add_match()
        status, result = self.call('/games/' + game_id + '/catalog')
        self.assertEqual(status, 503)
        self.assertIn('STEAM_API_KEY', result['detail'])
        self.assertEqual(self.steam.calls['/ISteamUserStats/GetSchemaForGame/v2/'], 0)

    def test_manual_counts_and_epic(self):
        settings = {'epic': True, 'completed': 3, 'total': 8}
        status, game = self.call('/games', {'title': 'Epic game', 'settings': settings})
        self.assertEqual(status, 200)
        self.assertEqual(game['completion'], 37.5)
        path = '/games/' + game['id']
        self.call(path + '/achievements', [{'name': 'Checklist entry', 'unlocked': True}], 'PUT')
        self.assertEqual(self.call(path + '/manual-settings', {**settings, 'completed': 9}, 'PUT')[0], 400)
        self.stop()
        self.start()
        saved = self.call(path)[1]
        self.assertEqual(saved['settings'], settings)
        self.assertEqual(saved['completion'], 37.5)
        self.assertEqual(self.call('/games?sort=highest')[1][0]['id'], game['id'])
        zero = self.call(path + '/manual-settings', {'epic': True, 'completed': 0, 'total': 0}, 'PUT')[1]
        self.assertEqual(zero['completion'], 0.0)
        checklist = self.call(path + '/manual-settings', {'epic': True}, 'PUT')[1]
        self.assertEqual(checklist['completion'], 100)
        self.assertTrue(checklist['settings']['epic'])

    def test_manual_progress(self):
        game = self.call('/games', {'title': 'Paper quest'})[1]
        path = '/games/' + game['id']
        rows = [{'name': 'First win', 'unlocked': True}]
        self.assertEqual(self.call(path + '/achievements', rows, 'PUT')[1]['completion'], 100)
        self.link_account()
        self.call('/sync', {})
        self.call('/account', method='DELETE')
        self.stop()
        self.start()
        self.assertEqual(self.call(path)[1]['achievements'][0]['name'], 'First win')
        self.assertEqual(self.steam.calls['/ISteamUserStats/GetPlayerAchievements/v1/'], 0)

    def test_link(self):
        steam_id = '76561198000000001'
        for value in [steam_id, 'https://steamcommunity.com/profiles/' + steam_id,
                      'some_gamer', 'https://steamcommunity.com/id/some_gamer/']:
            status, account = self.call('/account', {'profile': value}, 'PUT')
            self.assertEqual((status, account['steamId']), (200, steam_id))
        self.assertEqual(self.steam.calls['/ISteamUser/ResolveVanityURL/v1/'], 1)
        self.assertEqual(self.call('/account', {'profile': 'https://example.com/id/test'}, 'PUT')[0], 400)
        self.stop()
        self.start()
        self.assertEqual(self.call('/account')[1]['steamId'], steam_id)
        self.assertIsNone(self.call('/account', method='DELETE')[1]['steamId'])

    def test_background_artwork_does_not_sync_achievements(self):
        self.link_account()
        self.call('/games/import-profile', [{'appId': 987, 'title': 'Imported game'}])
        imported = self.call('/games')[1][0]
        self.assertIsNone(imported['metadata']['fetchedAt'])
        path = '/games/' + imported['id'] + '/artwork'
        self.assertEqual(self.call(path)[1]['artwork'][0], 'https://example.com/header')
        self.assertEqual(self.call(path)[0], 200)
        self.assertEqual(self.steam.calls['/api/appdetails'], 1)
        self.assertEqual(self.steam.calls['/ISteamUserStats/GetPlayerAchievements/v1/'], 0)
        self.assertEqual(self.call('/games')[1][0]['metadata']['artwork'][0], 'https://example.com/header')

    def test_artwork(self):
        hit = self.call('/search?q=test')[1][0]
        preview = self.call('/search/' + hit['choice'])[1]
        self.assertEqual((preview['type'], preview['parent']), ('dlc', 'Parent game'))
        added = self.call('/games', {'choice': hit['choice']})[1]
        detail = self.call('/games/' + added['id'])[1]
        self.assertEqual(detail['metadata'], added['metadata'])
        self.assertEqual(preview['artwork'], ['https://example.com/header', 'https://example.com/capsule',
                                               '/game-placeholder.png'])
        self.assertEqual(self.steam.calls['/api/appdetails'], 1)
        self.stop()
        self.start()
        self.assertEqual(self.call('/games')[1][0]['metadata'], detail['metadata'])

    def test_search(self):
        status, hits = self.call('/search?q=Test')
        self.assertEqual(status, 200)
        self.assertEqual(len(hits), 2)
        self.assertNotEqual(hits[0]['choice'], hits[1]['choice'])
        self.call('/search?q=test')
        self.assertEqual(self.steam.calls['/api/storesearch/'], 1)
        self.assertEqual(self.call('/games', {'choice': hits[1]['choice']})[0], 200)
        self.assertEqual(self.call('/games', {'choice': hits[1]['choice']})[0], 409)
        self.assertEqual(self.call('/games', {'title': 'Local only'})[0], 200)
        self.stop()
        self.start()
        self.assertEqual([g['title'] for g in self.call('/games')[1]], ['Same title', 'Local only'])


if __name__ == '__main__':
    unittest.main()
