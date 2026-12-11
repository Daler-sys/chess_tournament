# Smoke checklist

Run against the current production-like build before every teacher demo or release. Save screenshots and console/network errors for failed checks; file bugs separately.

## Core scenarios

- [ ] Home page opens, title is **Тактикон**, no console errors.
- [ ] Static assets return 200; no 404 on JS/CSS/fonts/images.
- [ ] Registration with a normal account.
- [ ] Login with username/password; logout; login again.
- [ ] Optional: login with Yandex ID; verify email/profile policy; verify existing account matching; verify account with 2FA.
- [ ] Tournaments: list → tournament page → join.
- [ ] Tournament leave/rejoin if supported by the tournament type.
- [ ] Daily puzzle + training puzzle; correct solution is accepted; already-solved/retry state is correct.
- [ ] Daily puzzle changes on the next `00:00 UTC`, not local midnight.
- [ ] Analysis: load a game, move on the board, inspect evaluation; opening explorer if enabled.
- [ ] Play with computer: choose level, bot answers; rematch if shown.
- [ ] Play a friend / create a private game if shown.
- [ ] Chat in game/lobby if enabled; profanity is masked for display; moderation receives original where intended.
- [ ] Mobile width 375 px: menu, board, login, tournament page, chat.
- [ ] Light + dark themes; key screens desktop + mobile.
- [ ] No Lichess branding/assets on modified Taktikon screens.

## API smoke

```powershell
.\scripts\smoke-api.ps1 -BaseUrl https://your-domain
```

Checks:

- `GET /api/puzzle/daily`
- `GET /api/puzzle/next`
- `GET /api/tournament`
- `GET /api/user/:name`

## Release report

- Build/commit:
- Environment:
- Browser/version:
- Desktop results:
- Mobile results:
- Light/dark results:
- Screenshots/video:
- Failed checks + links:
- Restart test:
- CI links:
