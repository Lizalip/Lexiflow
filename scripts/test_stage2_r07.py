import asyncio

from aiogram import Bot
from aiogram.client.session.base import BaseSession
from aiogram.methods import SendMessage
from aiogram.types import Update
from fastapi.testclient import TestClient
from stage2_r07 import bot_dispatcher, set_entitlement
from lexiflow_server.api import create_app
from lexiflow_server.service import Service


def test_operator_entitlement_and_consented_assignment(tmp_path):
    now = [int(1_800_000_000)]
    service = Service(tmp_path / 'r07.sqlite', 'LexiFlowTestBot', clock=lambda: now[0])
    api = TestClient(create_app(service))
    teacher = service.register(100, 'Test', 'Teacher', None, None, 'teacher')
    service.register(101, 'Test', 'Student', None, None, 'student')
    service.register(102, 'Test', 'Unlinked', None, None, 'student')

    def exchange(code):
        return api.post('/v1/auth/exchange', json={'code': code})

    def bearer(session):
        assert session.status_code == 200
        return {'Authorization': 'Bearer ' + session.json()['access_token']}

    assert exchange('bad').status_code == 422
    expired = service.issue_code(100)
    now[0] += 601
    assert exchange(expired).status_code == 401
    code = service.issue_code(100)
    session = exchange(code)
    staff = bearer(session)
    assert session.json()['me']['entitlement']['tier'] == 'free'
    assert api.get('/v1/links', headers=staff).status_code == 403
    assert exchange(code).status_code == 401

    set_entitlement(service, teacher['account_id'], 7)
    restarted_api = TestClient(create_app(Service(service.path, service.bot_name, clock=lambda: now[0])))
    assert restarted_api.get('/v1/me', headers=staff).json()['entitlement']['tier'] == 'premium'
    learner = bearer(exchange(service.issue_code(101)))
    invitation = api.post('/v1/student/invite', headers=learner).json()['url'].split('=')[-1]
    request, _, _ = service.request_link(100, invitation)
    assert api.get('/v1/links', headers=staff).json() == []
    service.consent(101, request, True)
    link = api.get('/v1/links', headers=staff).json()[0]['id']
    package = '44edcacb53eee7646ef86f84787157d6f5a34c69eb669c892e718e6a5bdcdfa4'
    item = {'entry_id': '3660824e-f10c-5bea-bfa5-6edcd5cd5739',
            'sense_id': '653543b2-b81e-533f-b543-a3d152532ff6'}
    assignment = api.post('/v1/assignments', headers=staff,
                          json=dict(client_request_id='pilot', link_id=link, title='Pilot',
                                    target_lang='en', package_sha256=package, items=[item])).json()
    assert assignment['progress']['mastered_count'] is None
    assert api.get('/v1/assignments', headers=learner).json()[0]['items'] == [item]
    assert set(assignment) == {'id', 'link_id', 'title', 'target_lang', 'package_sha256', 'items', 'progress'}
    unlinked = bearer(exchange(service.issue_code(102)))
    assert api.get('/v1/assignments', headers=unlinked).json() == []
    endpoint = f"/v1/assignments/{assignment['id']}/progress"
    zero = dict(mastered_count=0, revision=1, package_sha256=package)
    assert api.put(endpoint, headers=staff, json=zero).status_code == 403
    assert api.put(endpoint, headers=unlinked, json=zero).status_code in (403, 404)
    assert api.put(endpoint, headers=learner, json=dict(zero, package_sha256='0'*64)).status_code == 409
    assert api.put(endpoint, headers=learner, json=zero).json()['mastered_count'] == 0
    assert restarted_api.get('/v1/assignments', headers=staff).json()[0]['progress']['mastered_count'] == 0
    progress = dict(zero, mastered_count=1, revision=2)
    assert restarted_api.put(endpoint, headers=learner, json=progress).json()['mastered_count'] == 1
    assert restarted_api.get('/v1/assignments', headers=staff).json()[0]['progress']['mastered_count'] == 1
    assert api.post(f"/v1/assignments/{assignment['id']}/revoke", headers=staff).status_code == 200
    assert api.get('/v1/assignments', headers=learner).json() == []
    assert api.put(endpoint, headers=learner, json=progress).status_code == 404
    second = api.post('/v1/assignments', headers=staff,
                      json=dict(client_request_id='second', link_id=link, title='Second',
                                target_lang='en', package_sha256=package, items=[item])).json()
    assert api.post(f'/v1/links/{link}/revoke', headers=learner).status_code == 200
    assert api.get('/v1/assignments', headers=learner).json() == []
    assert api.put(f"/v1/assignments/{second['id']}/progress", headers=learner,
                   json=zero).status_code in (403, 404)
    set_entitlement(service, teacher['account_id'], 0)
    assert api.get('/v1/me', headers=staff).json()['entitlement']['tier'] == 'free'
    assert api.get('/v1/assignments', headers=learner).json() == []
    assert api.get('/v1/links', headers=staff).status_code == 403
    assert api.post('/v1/auth/logout', headers=staff).status_code == 200
    assert api.get('/v1/me', headers=staff).status_code == 401


def test_bot_blocks_legacy_purchase_callback_and_returns_own_test_id(tmp_path):
    class LocalTelegramSession(BaseSession):
        def __init__(self):
            super().__init__()
            self.messages = []

        async def make_request(self, bot, method, timeout=None):
            if isinstance(method, SendMessage):
                self.messages.append(method.text)
            return True

        async def close(self):
            pass

        async def stream_content(self, *args, **kwargs):
            raise AssertionError('The test never downloads Telegram content')

    service = Service(tmp_path / 'bot.sqlite', 'LexiFlowTestBot')
    account = service.register(100, 'Test', 'Teacher', None, None, 'teacher')
    pending = service.offer(100, 1)
    telegram = LocalTelegramSession()
    person = {'id': 100, 'first_name': 'Test', 'is_bot': False}
    message = {'message_id': 1, 'date': 1, 'chat': {'id': 100, 'type': 'private'}, 'from': person}

    async def dispatch():
        dispatcher = bot_dispatcher(service)
        async with Bot('123456:local-fixture', session=telegram) as bot:
            callback = {'id': 'callback', 'from': person, 'chat_instance': 'private',
                        'message': message, 'data': 'pay:' + pending}
            await dispatcher.feed_update(bot, Update.model_validate({'update_id': 1, 'callback_query': callback}))
            command = dict(message, text='/app_id',
                           entities=[{'type': 'bot_command', 'offset': 0, 'length': 7}])
            await dispatcher.feed_update(bot, Update.model_validate({'update_id': 2, 'message': command}))
            learner = {'id': 101, 'first_name': 'Test', 'is_bot': False}
            learner_message = {**message, 'chat': {'id': 101, 'type': 'private'}, 'from': learner}
            start = dict(learner_message, text='/start',
                         entities=[{'type': 'bot_command', 'offset': 0, 'length': 6}])
            await dispatcher.feed_update(bot, Update.model_validate({'update_id': 3, 'message': start}))
            for index, data in enumerate(('plans','code'),4):
                await dispatcher.feed_update(bot, Update.model_validate({
                    'update_id': index, 'callback_query': dict(callback,id=str(index),data=data)}))

    asyncio.run(dispatch())
    assert service.profile(100)['entitlement']['tier'] == 'free'
    assert 'выдаёт администратор' in telegram.messages[0]
    assert telegram.messages[1].endswith(account['account_id'])
    consent, premium, code_instructions = telegram.messages[2:]
    assert 'отчество и email' in consent and 'отдельного согласия' in consent
    assert 'вымышленные данные' in consent
    assert 'выдаёт администратор' in premium and '/app_id' in premium
    assert 'только в приложении' in code_instructions and '10 минут' in code_instructions
