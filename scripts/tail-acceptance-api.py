"""Create only the isolated acceptance team/project through authenticated APIs."""
import http.cookiejar
import json
import sys
from pathlib import Path
import urllib.error
import urllib.request


def main():
    if sys.argv[1:] not in ([], ['--start'], ['--retry-precall-1'], ['--verify-media']):
        raise ValueError('Only an explicit --start may submit the acceptance run')
    root = Path('/opt/antv/tail-acceptance')
    properties = dict(line.split('=', 1) for line in
                      (root / 'application.properties').read_text().splitlines() if '=' in line)
    if properties['spring.datasource.url'] != 'jdbc:mysql://127.0.0.1:3306/antv_tail_acceptance_20261130':
        raise ValueError('Unexpected acceptance database')
    cookies = http.cookiejar.CookieJar()
    client = urllib.request.build_opener(urllib.request.HTTPCookieProcessor(cookies))

    def request(path, body=None, tenant=None):
        headers = {'Content-Type': 'application/json'}
        for cookie in cookies:
            if cookie.name == 'XSRF-TOKEN':
                headers['X-XSRF-TOKEN'] = cookie.value
        if tenant is not None:
            headers['X-Tenant-Id'] = str(tenant)
        data = None if body is None else json.dumps(body).encode()
        req = urllib.request.Request('http://127.0.0.1:18084' + path, data=data, headers=headers)
        try:
            with client.open(req, timeout=30) as response:
                result = json.load(response)
        except urllib.error.HTTPError as error:
            # Do not print response bodies, cookies or credentials.
            try:
                code = json.load(error).get('errorCode', 'UNKNOWN')
            except (ValueError, AttributeError):
                code = 'NON_JSON'
            raise RuntimeError(f'{path}: HTTP {error.code}, code={code}') from None
        if result.get('success') is False:
            raise RuntimeError(f'{path}: application rejected request')
        return result.get('data', result)

    request('/actuator/health')
    login = request('/api/auth/login', {'mobile': '13800000997',
                                      'password': properties['TAIL_ACCEPTANCE_PASSWORD']})
    print('COOKIE_METADATA', [(cookie.name, cookie.secure, cookie.domain, cookie.path,
                               cookie.is_expired()) for cookie in cookies])
    teams = request('/api/tenants/my')
    matching = [team for team in teams if team['name'] == 'Tail 2s isolated COS acceptance 20261130']
    if len(matching) > 1:
        raise RuntimeError('Duplicate acceptance teams')
    team = matching[0] if matching else request('/api/tenants', {
        'name': 'Tail 2s isolated COS acceptance 20261130', 'type': 'STUDIO', 'description': 'Isolated acceptance'})
    tenant = team['id']
    if tenant < 900000000:
        raise RuntimeError('Acceptance tenant must have an isolated high ID before any media work')
    page = request('/api/projects?current=1&pageSize=100', tenant=tenant)
    projects = page['data']
    matching = [item for item in projects if item.get('code') == 'TAIL_ACCEPTANCE_20261130']
    if len(matching) > 1:
        raise RuntimeError('Duplicate acceptance projects')
    project = matching[0] if matching else request('/api/projects', {
        'name': 'Tail 2s acceptance', 'code': 'TAIL_ACCEPTANCE_20261130',
        'ownerId': login['user']['id']}, tenant)
    if project['id'] < 900000000:
        raise RuntimeError('Acceptance project must have an isolated high ID before any media work')
    result = {'tenantId': tenant, 'projectId': project['id'], 'userId': login['user']['id']}
    (root / 'fixture.json').write_text(json.dumps(result) + '\n')
    print('TAIL_ACCEPTANCE_API_OK', json.dumps(result))
    base = f"/api/projects/{project['id']}"
    if sys.argv[1:] == ['--verify-media']:
        preview = request(base + '/storyboards/4/video-continuation/clips/1/preview', tenant=tenant)
        path = preview['url']
        if not path.startswith('/materials/900000001/900000001/'):
            raise RuntimeError('Unexpected acceptance media path')
        url = 'http://127.0.0.1:18084' + path
        try:
            urllib.request.urlopen(url, timeout=30).close()
            raise RuntimeError('Unsigned business media unexpectedly accessible')
        except urllib.error.HTTPError as error:
            if error.code not in (401, 403):
                raise RuntimeError(f'Unexpected unsigned status {error.code}') from None
        with client.open(urllib.request.Request(url, headers={'Range': 'bytes=0-1023'}), timeout=30) as response:
            data = response.read(2048)
            if response.status != 206 or len(data) != 1024:
                raise RuntimeError(f'Unexpected range response {response.status}, bytes={len(data)}')
            if 'ftyp' not in data[:32].decode('latin1'):
                raise RuntimeError('Expected MP4 header')
            print('TAIL_ACCEPTANCE_PRIVATE_RANGE_OK', response.status, response.headers.get('Content-Range'))
        return
    if sys.argv[1:] == ['--retry-precall-1']:
        latest = request(base + '/video-continuation/runs/latest?episodeNo=1', tenant=tenant)
        if latest['id'] != 1 or latest['status'] != 'PAUSED':
            raise RuntimeError('Expected paused acceptance run 1')
        step = next(item for item in latest['steps'] if item['storyboardId'] == 3)
        if step['taskId'] != 1 or step['status'] != 'FAILED':
            raise RuntimeError('Expected reconciled failed task 1')
        run = request(base + '/video-continuation/runs/1/steps/3/retry', {'confirmedTaskId': 1}, tenant)
        print('TAIL_ACCEPTANCE_RETRY', run['id'], run['status'])
        return
    workspace = request(base + '/storyboard-workspace?episodeNo=1&pageSize=20', tenant=tenant)
    prompts = [
        'A red ceramic cup on a white table in a bright studio. Camera slowly moves right. No text, no people.',
        'Continue the previous camera movement to the right around the same red ceramic cup on the same white table. Preserve lighting and composition. No text, no people.',
    ]
    for number, prompt in enumerate(prompts, 1):
        existing = [shot for shot in workspace['storyboards'] if shot['shotNo'] == number]
        if not existing:
            request(base + '/storyboards', {'episodeNo': 1, 'shotNo': number,
                'visualDescription': prompt, 'videoPrompt': prompt,
                'durationSeconds': 4, 'shotType': 'MEDIUM', 'status': 'DRAFT'}, tenant)
    workspace = request(base + '/storyboard-workspace?episodeNo=1&pageSize=20', tenant=tenant)
    shots = sorted(workspace['storyboards'], key=lambda shot: shot['shotNo'])
    if len(shots) != 2:
        raise RuntimeError('Expected exactly two acceptance shots')
    payload = {'episodeNo': 1, 'choices': [], 'requests': []}
    for index, shot in enumerate(shots):
        payload['choices'].append({'storyboardId': shot['id'], 'regenerate': True,
            'breakBefore': index == 0, 'keepAudio': False})
        payload['requests'].append({'storyboardId': shot['id'], 'modelId': 4,
            'prompt': prompts[index], 'durationSeconds': 4, 'aspectRatio': '1:1',
            'resolution': '720p', 'generateAudio': False, 'watermark': False,
            'textOnly': True, 'skipUnavailableImages': True})
    preview = request(base + '/video-continuation/runs/preview', payload, tenant)
    (root / 'run-request.json').write_text(json.dumps(payload) + '\n')
    (root / 'run-preview.json').write_text(json.dumps(preview) + '\n')
    print('TAIL_ACCEPTANCE_PREVIEW', json.dumps(preview))
    if sys.argv[1:] == ['--start']:
        latest = request(base + '/video-continuation/runs/latest?episodeNo=1', tenant=tenant)
        if latest is not None:
            print('TAIL_ACCEPTANCE_EXISTING_RUN', latest['id'], latest['status'])
            return
        from decimal import Decimal
        if not preview['sufficient'] or Decimal(str(preview['totalPoints'])) > Decimal('13000'):
            raise RuntimeError('Acceptance preview exceeds funded budget')
        payload['budget'] = 13000
        run = request(base + '/video-continuation/runs', payload, tenant)
        (root / 'run-created.json').write_text(json.dumps(run) + '\n')
        print('TAIL_ACCEPTANCE_RUN_CREATED', run['id'], run['status'])


if __name__ == '__main__':
    main()
