# GosaKino v1.0.0 — сервер + Telegram-бот онлайн-кинотеатра

C++17, SQLite, без пуша, без секретов в коде. Видео сервер не хранит:
стриминг — range-прокси кусками (64 КиБ) от источника к плееру.

## Сборка и запуск

```bash
make            # serii-server (нужны g++, libssl-dev, libsqlite3 runtime или -dev)
make test       # 182 проверки ядра
cp config.example.env .env   # заполнить своими значениями, секреты только в env
set -a; . ./.env; set +a
./serii-server
```

Первый запуск: создать владельца (потом endpoint закрыт навсегда):

```bash
curl -X POST localhost:8090/api/v1/auth/bootstrap \
  -H 'Content-Type: application/json' \
  -d '{"username":"owner","password":"длинный-пароль","display_name":"Владелец"}'
```

Если задан `SERII_BOOTSTRAP_TOKEN`, нужен ещё заголовок `X-Bootstrap-Token`.
CMake тоже есть: `cmake -B build && cmake --build build && ctest --test-dir build`.

## Что внутри

- Каталог SQLite: сериалы → сезоны → серии → варианты (качество + озвучка +
  язык). Вариант: `source_type=url` или `telegram` (file_id, канал, message_id),
  флаг `is_reserve`. У сериала: описание, обложка `poster_url`, фон
  `backdrop_url`, жанры, рейтинг, год, `kind` (series/film), `status`.
- Аккаунты: максимум 5, роли `owner` / `viewer` / `disabled`. Регистрация
  только по приглашению владельца: код одноразовый, живёт сутки, хранится хэшем.
- Сессии: максимум 3 устройства на аккаунт (4-е — отказ 409, сначала отозвать
  сессию), токен 30 дней, в БД только SHA-256 хэш токена. Пароли — PBKDF2-HMAC-SHA256, 100k итераций, соль на пользователя.
- Прогресс: клиент шлёт `POST /progress` каждые 10 секунд (и на паузе/выходе).
  ≥90% — просмотрено, уходит из «Продолжить», ответ содержит следующую серию.
  Следующая — строго номер+1; дырка (E03 нет, E04 есть) — стоп
  (`next_reason:"hole"`), прыжка через дырку нет. Конец сезона → S+1E01,
  дырка в сезонах — тоже стоп.
- Избранное / посмотреть позже / история (история пишется из прогресса,
  не чаще раза в час на серию).
- Уведомления: максимум 5 в день на пользователя, тихие часы 23:00–09:00
  (часовой пояс — `SERII_TZ_OFFSET_MIN`, по умолчанию +03:00): ночные
  откладываются до 09:00. Доставка: опрос в приложении + Telegram.
  Пуша (APNS/FCM) нет — сознательно.
- Офлайн-манифест: имя файла, размер, mime, путь скачивания, range/resume,
  рекомендуемый чанк 1 МиБ. Скачивание — тот же range-стрим с токеном.
- Бэкап JSON: экспорт/импорт каталога, пользователей (хэши паролей!),
  прогресса, списков. Сессии/приглашения/коды привязки не экспортируются;
  после импорта все сессии отозваны. Импорт требует, чтобы текущий владелец
  был в бэкапе владельцем, иначе отказ (защита от локаута).
- Стриминг: `GET /api/v1/stream/{variant_id}` с `Range` — проксирует Range
  источнику, отдаёт 206/Content-Range, тело идёт кусками, на диск не пишется
  и целиком в память не грузится. Если основной источник упал до заголовков
  (сеть/403/404/5xx) — автоматический переход на резервный вариант серии.
  `source_url` и `telegram_file_id` зрителям не отдаются, только владельцу.
- Telegram-бот (long polling, токен только из env, без токена бот выключен):
  `/start /help /link КОД /catalog /continue /fav /later /whoami`, владельцу
  `/invite`, админу `/admin` и `/add`. Привязка аккаунта кодом из приложения
  (10 минут).
- **Загрузка серий через бота — только admin Telegram ID.** В env задаётся
  `SERII_TELEGRAM_ADMIN_ID=<числовой id>` (алиас `GOSAKINO_TELEGRAM_ADMIN_ID`).
  Сервер проверяет `from.id` каждого сообщения: файл/ссылка от любого другого
  аккаунта — явный отказ в чат и ноль записей в каталог (проверка внутри
  `Store::ingestTelegramFile/Link`, не только в боте). Если admin ID не задан,
  загружать может только аккаунт владельца, привязанный в Telegram.
  Файл: видео с подписью «Название S01E01» → вариант по `file_id`, видео не
  скачивается. Ссылка: «Название S01E01 https://…» одним сообщением или
  `/add Название S01E01 https://…` → вариант-ссылка. Качество/озвучка
  подхватываются из подписи (1080p, дубляж, субтитры).
  Резервный канал: видео из канала `SERII_TELEGRAM_RESERVE_CHANNEL_ID`
  (бот — админ канала) сохраняется резервным вариантом по `file_id`;
  чужие каналы игнорируются.

## Разбор имён (S02E05)

Понимает: `S02E05`, `s2e5`, `S02.E05`, `S02 E05`, `2x05`,
`Season 2 Episode 5`, `Сезон 2 Серия 5`, диапазон `S02E05-E06`/`S02E05E06`
(хранится первая серия, конец возвращается в ответе). Качество из имени:
`2160p/4K/UHD`, `1080p`, `720p`, `480p`, `360p`. Подсказки озвучки:
`sub`/субтитры, `dub`/дубляж/озвучка. Название сериала — текст до токена
SxxExx, разделители `. _ -` превращаются в пробелы.
Проверка без записи: `POST /api/v1/catalog/parse {"name":"..."}` (владелец не нужен, нужен логин).

## REST API (для APK/IPA), база `/api/v1`, JSON, `Authorization: Bearer <token>`

Публичные: `GET /health`, `POST /auth/bootstrap`, `POST /auth/register`
(`invite_code,username,password`), `POST /auth/login`
(`username,password,device_id,device_name`), вход через бота
`POST /auth/bot-login/start`, `GET /auth/bot-login/status?code=`
(`confirm` — только бэкенд бота, см. раздел ниже).

Аккаунт: `POST /auth/logout`, `GET /me` (в ответе `is_owner`/`is_admin` —
по нему приложения показывают админ-меню), `POST /invites` (владелец),
`GET /users` (владелец), `POST /users/{id}/role` (владелец),
`GET /users/{id}/sessions`, `DELETE /sessions/{id}`,
`POST /telegram/link-code`.

Админ (только владелец, зрителю 403 `owner_only`): `GET /admin/overview`
(статистика, каталог, настроен ли admin Telegram ID — сам ID не отдаётся),
`POST /admin/shows` и `PUT /admin/shows/{id}` — макет сериала одной
операцией: `title, original_title, description, poster_url, backdrop_url,
year, rating, genres[], kind, status, seasons[{season_number, title,
episodes[{episode_number, title, duration_min, source_url |
telegram_file_id, quality, voice}]}]`. Весь макет валидируется до записи:
битая ссылка/вариант без источника — 400 и ничего не создаётся. Ответ —
полное дерево с `file_id`/`source_url` (их видит только владелец).

Каталог: `GET /shows?search=`, `GET /shows/{id}` (дерево сезонов/серий/вариантов),
`POST /shows`, `PUT|DELETE /shows/{id}`, `POST /shows/{id}/seasons`,
`POST /seasons/{id}/episodes`, `POST /episodes/{id}/variants`,
`DELETE /variants/{id}`, `POST /catalog/ingest` (по имени файла + источник),
`POST /catalog/parse`. Записи каталога — только владелец.

Просмотр: `POST /progress` (`episode_id,variant_id,position_sec,duration_sec`),
`GET /continue`, `GET /episodes/{id}/next`, `POST /episodes/{id}/watched`,
`GET|POST /favorites[/{show_id}]`, `GET|POST /later[/{show_id}]`
(POST — тоггл), `GET|DELETE /history`, `GET /stream/{variant_id}` (Range),
`GET /offline/manifest/{episode_id}?variant_id=`.

Уведомления и бэкап: `GET /notifications`, `POST /notifications` (владелец,
рассылка всем активным), `POST /notifications/read`,
`GET /backup/export`, `POST /backup/import` (владелец).

Ошибки: `{"error":"код","message":"..."}` + HTTP-статус
(401 нет сессии, 403 не владелец/выключен, 404, 409 лимиты/конфликты,
410 истёк код, 422 не разобралось, 429 лимит уведомлений, 502 источник недоступен).

## Конвейер загрузки 50 ГБ (ingest_queue)

Большой исходник не качается весь и не хранится на сервере: качества идут
строго по очереди `240 → 360 → 480 → 720 → 1080 → 1440 → 2160`, одна
активная задача на весь конвейер (параллельных загрузок нет — диск и RAM
ограничены). Воркер (видеобот) работает так: скачал одно качество →
опубликовал его в Telegram-канал → `complete` с `file_id` (сервер создаёт
variant серии) → удалил локальный файл → следующее качество той же задачи.
Только владелец (`owner`), зрителю 403 `owner_only`.

- `POST /api/v1/admin/conveyor {episode_id, title, source_url, qualities?}` —
  поставить задачу. `qualities` необязателен (по умолчанию вся лестница),
  можно подмножество числами или строками (`720`, `"720p"`, `"4K"`); порядок
  в запросе не важен, сервер сортирует по лестнице, дубли убирает, качество
  вне лестницы — 400.
- `GET /api/v1/admin/conveyor` — список задач + `active_task_id`. У задачи:
  `status` (`queued|downloading|paused|done`), `pending_qualities`,
  `done_qualities`, `current_quality`, `downloaded_percent`,
  `partial_deleted`, `attempts`, `last_error`.
- `POST /api/v1/admin/conveyor/next` — занять самую старую `queued`/`paused`
  задачу (`status=downloading`, ответ `{claimed:true, task, quality}`). Если
  задача уже качается, второй не стартует: ответ `{claimed:false, task:
  <активная>}`. Очередь пуста — `{claimed:false, task:null}`.
- `POST /api/v1/admin/conveyor/complete {task_id, telegram_file_id, quality,
  voice?, language?, file_size?, mime?}` — опубликовать скачанное качество:
  создаётся telegram-variant серии (`quality` вида `720p`), качество уходит
  из `pending` в `done`, ответ содержит `variant`, `next_quality` и
  `delete_local_file:true` — локальный файл воркер удаляет сразу после
  публикации, затем качает `next_quality` той же задачи. Качество не по
  порядку — 409 `quality_out_of_order`. После последнего качества задача
  `done`.
- `POST /api/v1/admin/conveyor/fail {task_id, reason: disk_full|error,
  downloaded_percent}` — сбой посреди загрузки. `disk_full` (например, диск
  кончился на 60%): недокачанный файл воркер удаляет, задача уходит в
  `paused`, `partial_deleted:true`, уже опубликованные качества остаются
  опубликованными и не перекачиваются; продолжение — следующий `next`
  возобновляет задачу с `resume_quality` (первое неопубликованное).
  `error` — задача возвращается в `queued` на повтор. Сервер сам файлы не
  трогает: удаление partial/локального файла — обязанность воркера, сервер
  фиксирует факт и отдаёт `delete_partial_file:true`/`delete_local_file:true`.

## Вход через бота (bot-login) и QR на ТВ

Вход без пароля с телевизора/приложения: приложение показывает код/QR,
пользователь подтверждает в боте, приложение забирает сессию опросом.

- `POST /api/v1/auth/bot-login/start` (публично, можно
  `{device_id, device_name}`) → `{code, deep_link:
  "https://t.me/VideoSoboyBot?start=gosakino_<code>", expires, ttl_sec:600}`.
  Код живёт 10 минут и хранится только SHA-256-хэшем (как приглашения и
  коды привязки).
- **QR на ТВ кодирует ровно этот `deep_link`** — отдельного QR-эндпоинта нет:
  клиент рисует QR из `deep_link` ответа `start`, телефон сканирует и
  открывает бота с payload `gosakino_<code>`.
- `POST /api/v1/auth/bot-login/confirm {code, telegram_id, name}` — вызывает
  бэкенд бота с настоящим `from.id` отправителя (payload можно передавать с
  префиксом `gosakino_`). Подтвердить может только admin Telegram ID
  (`SERII_TELEGRAM_ADMIN_ID`, проверка `isTelegramAdmin`) или владелец,
  уже привязанный в Telegram; чужой `telegram_id` — 403, код остаётся
  `pending`. Аккаунт: привязанный к этому Telegram → он; иначе аккаунт
  владельца привязывается к этому Telegram ID; если пользователей ещё нет,
  создаётся владелец. Ответ — `{token, user, expires_at, status:"confirmed"}`
  (сессия обычная, лимит 3 устройств действует).
- `GET /api/v1/auth/bot-login/status?code=<code>` → `{status:"pending"}` |
  `{status:"confirmed", user, token}` — токен отдаётся ровно один раз
  (повторный опрос: `confirmed` без токена) и только в пределах TTL |
  `{status:"expired"}` (истёк или такого кода нет — неотличимо).
- ⚠️ `telegram_id` в `confirm` доверяется вызывающему: если сервер доступен
  не только боту, задайте `SERII_BOT_LOGIN_SECRET` — тогда `confirm`
  требует заголовок `X-Bot-Secret` с этим значением (бот шлёт его из своего
  env). Без секрета держите `confirm` во внутренней сети.

## Честные ограничения v1.0.0

- Нет пуша (APNS/FCM) — уведомления только опросом в приложении и Telegram.
- Telegram file_id через облачный Bot API: скачивание файла ограничено 20 МБ.
  Резервные серии больше 20 МБ через облачный API не отдадутся — нужен
  локальный Bot API сервер (тогда меняется только базовый URL в `telegram.cpp`,
  сейчас он зашит на api.telegram.org) или основной URL-источник.
- Нет TLS в самом сервере: наружу — только за reverse-proxy (nginx/Caddy)
  или в домашней сети/VPN. Токен в query (`?token=`) поддержан для плееров
  без заголовков, но он светится в логах прокси — предпочитать заголовок.
- Один процесс, поток на соединение, одна SQLite-база с общей блокировкой:
  рассчитано на семью (≤5 аккаунтов), не на публичный сервис.
- Нет транскодинга и HLS: плеер должен уметь формат источника (mp4/mkv как есть).
- Bootstrap открыт, пока нет ни одного пользователя: первый запуск делать
  локально или с `SERII_BOOTSTRAP_TOKEN`.
- Уведомления о новых сериях автоматически не создаются — владелец шлёт
  рассылку `POST /notifications` (или это добавит клиент/бот позже).
- Бот не проверен на живом Telegram в этой среде (нет токена): логика команд
  и ингеста покрыта тестами ядра, сетевой слой — смоуком range-прокси.

## GosaKino + видеобот (общий каталог)

Одна SQLite на сервер и видеобот: `SERII_DB` = `GOSAKINO_DB_FILE` бота.
Серии, разрезанные ботом по главам/таймкодам, пишутся в
`shows/seasons/episodes/variants` и видны приложениям; расписание
(`gk_schedule`), «я смотрю»/избранное бота (`gk_watch`/`gk_fav`) и общий
кэш file_id (`gk_file_cache`) лежат в той же базе. API: `GET /schedule`,
`POST /schedule` и `DELETE /schedule/{id}` (владелец), `GET /stats`
(владелец). Загрузка серий ботом — только админ
`SERII_TELEGRAM_ADMIN_ID`.

## Умный мозг GosaKino (без LLM, лимит RAM 200 МБ)

`src/smart.hpp/.cpp` — «супер умная, кастрированная под задачу» ИИ:
только правила + маленькая статистика, никакой тяжёлой LLM и файлов
моделей. Всё ограничено по построению, чтобы сервер жил в systemd
`MemoryMax=200M` (юнит: `deploy/gosakino.service`, `MemoryHigh=160M`,
`MemorySwapMax=2G` — холодное уходит в свап: медленно, но оперативы
почти не ест; SQLite-кэш в коде урезан до 2 МиБ, mmap выключен).

- Разбор названий: `S02E05`, `2x05`, «2 сезон 5 серия», «серии 5-6»,
  абсолютный номер аниме «- 105» (честно низкая уверенность), фильм по
  году/качеству, название серии после токена, студия озвучки
  (LostFilm, Кубик в Кубе, AniLibria…), качество/источник, `confidence`
  0–100, `needs_review`, причины кодами, нормализация ё/транслит и
  похожесть названий для дублей в каталоге. Ингест (по имени и из
  Telegram) идёт через этот же разбор.
- Главы по таймкодам: `00:00 Интро`, `[12:34] Серия 2`,
  `1:02:03-1:24:00 Финал` — сортировка, дедуп, концы из следующей главы
  или длительности, тип главы (intro/outro/recap/episode/credits/…),
  сегменты серий в сборнике. Без таймкодов — равная нарезка, помеченная
  `estimated` с уверенностью 30, а не выданная за правду.
- Рекомендации по вкусу: профиль из избранного/«позже»/прогресса
  (досмотрел — плюс, бросил в начале — минус, затухание по давности),
  жанры/тип/эпоха/токены названия, рейтинг, свежесть, штраф за
  досмотренное и уже любимое, разнообразие (не десять одинаковых
  хорроров подряд), объяснения по-русски («любишь жанр: хоррор»).
  Холодный старт — по рейтингу каталога.
- Обучение правкам: владелец учит исправления
  (`POST /ai/corrections {name, title|season|episode|quality|voice}`) —
  алиас названия применяется к следующим сериям, после двух
  подтверждений ещё и нечётко (опечатка в названии); изменил мнение —
  урок заменяется, а не голосует сам с собой. Вкус учится фидбеком
  (`POST /ai/feedback {show_id, action: like|dislike|skip|
  not_interested|more_like_this|less_like_this|abandoned|finished}`),
  веса зажаты в [-5,5], скорость обучения падает с повторами.
  Состояние — таблицы `gk_ai_corrections`/`gk_ai_taste` в той же
  SQLite, с обрезкой (2000/512 строк), в RAM ничего не копится.

API (нужен логин; правки и статистика — только владелец):
`POST /ai/parse {name, description?, duration_sec?, episode_count?}`
(он же расширенный `POST /catalog/parse`, старые поля сохранены),
`POST /ai/chapters {text, duration_sec?, episode_count?}`,
`GET /ai/recommendations?limit=10`, `POST /ai/feedback`,
`POST /ai/corrections`, `GET /ai/stats` (счётчики обучения, RSS, капы).

Потолки: имя ≤1 КиБ, текст глав ≤64 КиБ/200 глав, кандидатов ≤500,
рекомендаций ≤20, признаков вкуса ≤256. Честно: это не понимание языка,
а аккуратные правила под каталог семьи — на странном названии мозг
скажет `needs_review`, а не выдумает серию.
