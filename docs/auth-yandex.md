# Вход через Яндекс ID

Интеграция выключена, пока не заданы обе переменные окружения. Кнопка «Войти через Яндекс ID» на `/login` появляется только при наличии обеих.

## Регистрация приложения

1. Откройте [Яндекс OAuth](https://oauth.yandex.com/) и создайте приложение.
2. Выберите платформу **Веб-сервисы**.
3. Redirect URI: `${PUBLIC_BASE_URL}/auth/yandex/callback`. Для локальной проверки: `http://localhost:8080/auth/yandex/callback`.
4. Разрешите права Яндекс ID:
   - `login:info` — логин / имя и уникальный ID;
   - `login:email` — email.
5. Не запрашивайте дополнительные права (аватар, телефон, дата рождения, сервисы Яндекса) для этой функции.
6. Сохраните App ID и App secret. Не коммитьте их.

## Конфигурация

```text
YANDEX_CLIENT_ID=<App ID>
YANDEX_CLIENT_SECRET=<App secret>
```

`PUBLIC_BASE_URL` должен совпадать с реальным origin сайта. В `lila-docker` проверьте `LILA_DOMAIN`, `LILA_URL` и reverse proxy; registered Redirect URI должен **точно** совпадать с `${baseUrl}/auth/yandex/callback`, включая `http`/`https`, домен и отсутствие лишнего slash. `routes.YandexAuth.callback` генерирует `/auth/yandex/callback`.

## Поведение

- `/auth/yandex` запускает OAuth2 Authorization Code + PKCE S256.
- Короткоживущие `state` + verifier хранятся server-side; `state` одноразовый. CSRF OAuth защищается `state`; POST 2FA защищается `state`/Origin CSRF-проверками и одноразовым pending ID.
- Scope: `login:info,login:email`.
- Уникальный Яндекс `id` связывается с `userId` в Mongo collection `oauth_yandex`. Документы автоматически создаются; migration не нужна. `_id` — Яндекс user id, `userId` — Taktikon user id, `createdAt` — время связывания.
- Уже связанный Яндекс ID входит в соответствующий аккаунт даже если email больше не возвращается.
- Новый пользователь: если provider match нет, `default_email` используется для поиска существующего аккаунта; если аккаунта нет — создаётся аккаунт с generated safe username и random password. `mustConfirmEmail=false` основано на том, что email приходит от Яндекс ID; проверить это политикой Яндекса перед production.
- **Не предоставлять `login:email` для создания нового аккаунта?** Тогда создание нового аккаунта без email не сработает; уже связанные аккаунты продолжат вход. Выбор должен соответствовать privacy policy.
- Существующий аккаунт по email автоматически линкуется к Яндекс ID; проверьте правило account takeover с privacy/security team перед production.
- Closed accounts rejected.
- Если у аккаунта включена двухфакторная аутентификация, после Яндекса требуется TOTP. TOTP не обходится.
- `modApi`, DB-пароль, существующие password login и другие функции не меняются.
- Remember-me session создаётся только после всех проверок; session id генерирует существующий `SecurityApi.saveAuthentication`.

## Проверка

1. Не заданы env → кнопка скрыта; `/auth/yandex` отвечает unavailable.
2. Заданы env → `/auth/yandex`; consent; callback.
3. Новый пользователь + email → created + logged in.
4. Повторный вход → тот же `_id` / `userId`.
5. Существующий email → linked, не создаётся дубликат.
6. Нет email → linked login работает; новый аккаунт требует email.
7. Closed account rejected.
8. TOTP account → Яндекс + valid TOTP; invalid/expired TOTP rejected.
9. Wrong/expired/reused `state`, `code`, PKCE verifier rejected; provider error doesn't reveal secrets.
10. CSRF cross-origin POST rejected; `GET /auth/yandex/callback` on wrong origin still requires valid `state`.
11. Light/dark, desktop + mobile, `375px`; screenshots before/after.

## Операционные замечания

- Backup `oauth_yandex`, `user4`, session data по обычному backup plan.
- Revoke/remove `oauth_yandex` links по решению support/privacy team; удаление link не удаляет аккаунт.
- Rotate `YANDEX_CLIENT_SECRET` если утечка; restart app; проверить login. `YANDEX_CLIENT_ID` rotation требует update Яндекс app.
- Не логировать `access_token`, `client_secret`, OAuth `code`, PKCE verifier или полный profile payload.
