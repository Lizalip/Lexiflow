"""Local operator commands for the existing R07 demonstration backend."""
import argparse
import asyncio
import os
import re
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / 'telegram_bot'))
from lexiflow_server.config import settings
from lexiflow_server.service import Rejected, Service


def set_entitlement(service, account_id, days):
    """Grant an expiry or clear it in the explicitly selected test database."""
    if not re.fullmatch(r'[A-Za-z0-9_-]{22}', account_id) or not 0 <= days <= 30:
        raise ValueError('Expected an account ID and 0–30 days')
    with service.tx() as database:
        until = service.now() + days * 86400 if days else None
        changed = database.execute('UPDATE accounts SET until=? WHERE id=?', (until, account_id))
        if changed.rowcount != 1:
            raise ValueError('Test account not found')


def bot_dispatcher(service):
    from aiogram import Dispatcher, F, Router
    from aiogram.filters import Command
    from lexiflow_server.bot import MENU, router_for

    controls = Router()
    controls.message.filter(F.chat.type == 'private')
    controls.callback_query.filter(F.message.chat.type == 'private')

    @controls.message(Command('app_id'))
    async def account_id(message):
        try:
            account = service.profile(message.from_user.id)
        except Rejected:
            await message.answer('Для подключения учебного аккаунта откройте /start.')
            return
        await message.answer('ID для администратора (это не код входа): ' + account['account_id'])

    @controls.callback_query((F.data == 'plans') | F.data.startswith('plan:') | F.data.startswith('pay:'))
    async def admin_premium(query):
        await query.answer()
        try:
            service.profile(query.from_user.id)
        except Rejected:
            await query.message.answer('Сначала подключите учебный аккаунт через /start.')
            return
        await query.message.answer(
            'В учебной версии Premium выдаёт администратор. Сообщите ему, что хотите попробовать Premium. '
            'Если администратор попросит ID аккаунта, получите его командой /app_id. Код входа передавать нельзя.',
            reply_markup=MENU)

    dispatcher = Dispatcher()
    dispatcher.include_router(controls)
    dispatcher.include_router(router_for(service))
    return dispatcher


async def poll(service, name, token):
    from aiogram import Bot
    from aiogram.exceptions import TelegramAPIError

    dispatcher = bot_dispatcher(service)
    async with Bot(token) as bot:
        try:
            identity = await bot.get_me()
        except TelegramAPIError as error:
            raise RuntimeError('Test bot authorization or Telegram connectivity failed') from error
        if (identity.username or '').lower() != name.lower():
            raise ValueError('BOT_USERNAME does not match the test bot')
        print('Telegram bot identity verified. Polling enabled.', flush=True)
        await dispatcher.start_polling(bot, allowed_updates=dispatcher.resolve_used_update_types())


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    commands = parser.add_subparsers(dest='command', required=True)
    api = commands.add_parser('api')
    api.add_argument('--port', type=int, default=8765)
    api.add_argument('--tls-cert', type=Path)
    api.add_argument('--tls-key', type=Path)
    commands.add_parser('bot')
    grant = commands.add_parser('grant')
    grant.add_argument('account_id')
    grant.add_argument('--days', type=int, choices=range(1, 31), default=7, metavar='1–30')
    commands.add_parser('revoke').add_argument('account_id')
    args = parser.parse_args()
    try:
        database, name, token = settings()
        if not os.environ.get('LEXIFLOW_DB', '').strip():
            raise ValueError('Set LEXIFLOW_DB explicitly to the isolated test database')
        service = Service(database, name)
        if args.command == 'api':
            import uvicorn
            from lexiflow_server.api import create_app
            if bool(args.tls_cert) != bool(args.tls_key):
                raise ValueError('Supply both --tls-cert and --tls-key')
            uvicorn.run(create_app(service), host='127.0.0.1', port=args.port, access_log=False,
                        ssl_certfile=args.tls_cert, ssl_keyfile=args.tls_key)
        elif args.command == 'bot':
            if not token:
                raise ValueError('Set BOT_TOKEN locally in telegram_bot/.env')
            asyncio.run(poll(service, name, token))
        else:
            set_entitlement(service, args.account_id, args.days if args.command == 'grant' else 0)
            print('Test entitlement updated.')
    except (ValueError, RuntimeError) as error:
        parser.exit(2, f'{error}\n')


if __name__ == '__main__':
    main()
