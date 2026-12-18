# Пульсграм для iOS — сборка на Mac

Ты (Claude Code на Mac пользователя) собираешь «Пульсграм» для iPhone: официальные исходники Telegram-iOS
плюс то же, что уже есть в Android-версии:
- VPN-ключи Xray (vless/vmess/trojan/ss) и подписки https://;
- дизайн Nothing;
- шесть значков приложения.

Пользователь чинит телефоны и гаджеты, не программист. Отвечай по-русски, коротко, по шагам.
Перед каждым изменением говори, что и зачем меняешь.

## Правила (не нарушать)
- **Секреты только в `~/pulsgram-secrets/`, никогда в git и не в чат.** Секреты: api_id/api_hash, Team ID, сертификаты, профили.
- **Не проси пользователя присылать ключи в чат.** Они уже лежат в `telegram-api.txt` из архива `pulsgram-secrets.zip`.
- **Не называй приложение «Telegram»** и не используй их логотип (бумажный самолётик). Это условие Telegram для форков (README исходников).
- **Код форка должен быть опубликован (GPL).** Ничего не выкладывай без согласия пользователя.
- **Не отключай проверки парсера ключей**, чтобы «позеленело».
- **Сначала добейся сборки без правок**, потом вноси изменения по одному этапу и после каждого пересобирай.
- **В исходниках есть свой `CLAUDE.md` от Telegram.** Он написан для их внутренней сборки: git-репозиторий подписи на gitlab, `TELEGRAM_CODESIGNING_GIT_PASSWORD`. Эти части к нам не относятся; полезно оттуда только описание модулей.

## Что в этом ките
| Путь | Что это |
|---|---|
| `config.env` | Название, bundle id, закреплённые коммиты Telegram-iOS (13.5) и Xray |
| `scripts/make_config.sh` | Создаёт `~/pulsgram-secrets/ios-configuration.json` для Make.py (api_id/api_hash + Team ID) |
| `resources/icons/` | Шесть значков 1024×1024 (PNG и SVG): Pulsgram (основной), Nothing, Nothing светлый, Красный, Графит, Закат |
| `resources/fonts/dotgothic16.ttf` | Точечный шрифт для заголовков (OFL, латиница и кириллица) |
| `resources/wallpapers/` | Обои «точечная сетка» для тем Nothing: светлая и тёмная |
| `reference/android/` | Рабочий и проверенный код Android-версии. Его надо перенести на Swift (см. этапы 3–4) |

## Этап 0. Проверка Mac
Проверь и покажи пользователю, чего не хватает:
- **macOS и Xcode:** `sw_vers`, `xcodebuild -version`. Telegram-iOS 13.5 требует **Xcode 27.1** (файл
  `versions.json`). Другая версия Xcode — сначала пробуй с флагом `--overrideXcodeVersion`; если не соберётся, нужен Xcode 27.1
  (developer.apple.com/download/applications).
- **Command Line Tools и лицензия:** `xcode-select -p`, `sudo xcodebuild -license accept` — пусть пользователь запустит sudo-команды сам.
- **Место:** `df -h ~` — нужно не меньше **100 ГБ** свободного места.
- **Go:** `brew install go` или с go.dev; нужен для Xray.
- **Python 3:** есть в macOS.
- **Bazel:** Make.py скачивает его сам.
- **Аккаунт Apple в Xcode:** Xcode → Settings → Accounts → войти с платным аккаунтом разработчика.
  Team ID: developer.apple.com → Account → Membership details.

## Этап 1. Исходники и чистая сборка
```bash
source config.env
mkdir -p ~/pulsgram-ios && cd ~/pulsgram-ios
git clone --recursive -j8 "$UPSTREAM_REPO" tg && cd tg && git checkout "$UPSTREAM_COMMIT" \
  && git submodule update --init --recursive -j8
cd <папка кита> && bash scripts/make_config.sh      # спросит Team ID
```
Сначала собери **без изменений** для симулятора (подпись не нужна), чтобы проверить окружение:
```bash
cd ~/pulsgram-ios/tg
python3 build-system/Make/Make.py --cacheDir="$HOME/telegram-bazel-cache" build \
  --configurationPath="$HOME/pulsgram-secrets/ios-configuration.json" \
  --codesigningInformationPath=build-system/fake-codesigning --disableProvisioningProfiles \
  --buildNumber=1 --configuration=debug_sim_arm64
```
- Первая сборка длится 1–2 часа.
- Длинные команды запускай в фоне и следи за логом.
- Если упало — читай первую ошибку и чини окружение, а не код Telegram.

Затем проект Xcode с автоматической подписью для установки на iPhone пользователя по кабелю:
```bash
python3 build-system/Make/Make.py --cacheDir="$HOME/telegram-bazel-cache" generateProject \
  --configurationPath="$HOME/pulsgram-secrets/ios-configuration.json" --xcodeManagedCodesigning
```
Дальше пользователь открывает `Telegram/Telegram.xcodeproj`, выбирает свой iPhone и жмёт Run.
- Xcode сам создаст App ID и профили для приложения и расширений: Share, NotificationService, Widget, Intents и т.д.
- Если Xcode попросит включить «Режим разработчика» на iPhone (Настройки → Конфиденциальность и безопасность), объясни как.

**Только после успешного запуска на телефоне** переходи к правкам. Свои изменения держи в git-ветке `pulsgram`
(`git switch -c pulsgram`) и коммить по этапам, чтобы при обновлении Telegram их можно было перенести.

## Этап 2. Название и значки
- **Название под значком:** `CFBundleDisplayName` = «Пульсграм» в `Telegram/Telegram-iOS/Info.plist` (и в локализациях
  `InfoPlist.strings`, если там задано). В тексте интерфейса «Telegram» как имя приложения менять не обязательно.
- **Основной значок:** `resources/icons/1-Pulsgram.png` → `Telegram/Telegram-iOS/DefaultAppIcon.xcassets` и набор `BlueIcon.appiconset`
  в `AppIcons.xcassets` (оба подключаются в `Telegram/BUILD`, ищи `AppIcon`).
- **Альтернативные значки:** у Telegram есть экран смены значка (`AlternateIcons.plist`, `AppIcons.xcassets`,
  `AddAlternateIcons.sh`, список иконок в коде настроек «Оформление» — ищи `alternateIconName`/`PresentationAppIcon`).
  - Замени их набор на наши пять: Nothing, NothingLight, Red, Graphite, Sunset.
  - Премиум-значки Telegram убери.
  - Фирменный логотип Telegram нигде не должен остаться.

## Этап 3. VPN-ключи (Xray)
Как устроено в Android-версии (см. `reference/android/`):
- Xray-core работает **внутри приложения** и поднимает SOCKS5 на 127.0.0.1 со случайным портом и логином/паролем.
- Telegram ходит в сеть через этот SOCKS5. Системный VPN не используется, поэтому Network Extension не нужен.

1. **Библиотека.** Склонируй `XRAY_LIB_REPO` на `XRAY_LIB_COMMIT` и собери под iOS:
   ```bash
   go install golang.org/x/mobile/cmd/gomobile@<версия из go.mod> golang.org/x/mobile/cmd/gobind@<та же>
   gomobile init
   gomobile bind -target=ios,iossimulator -iosversion 15.0 -trimpath -ldflags='-s -w -buildid= -checklinkname=0' \
     -o Libv2ray.xcframework ./
   ```
   - Если пакет не собирается под iOS из-за Android-специфичного кода, есть запасной вариант: `github.com/XTLS/libXray`,
     у него есть готовый скрипт сборки xcframework. Сохрани ту же версию Xray-core (`XRAY_CORE_VERSION`).
   - Подключи xcframework в Bazel: `apple_static_xcframework_import` из rules_apple (`build-system/bazel-rules/rules_apple`). Новый модуль положи в
     `submodules/PulsgramXray/` с `BUILD`.
2. **Разбор ключей — перенеси на Swift** `XrayLinks.java` (ссылка → JSON-конфиг Xray) и `XraySubscription.java`
   (загрузка подписки: base64, текст или JSON, редиректы, UA `v2rayNG/1.10.0`, лимит 4 МБ).
   - Логику и проверки сохрани: например, vless/trojan без TLS на публичный адрес отклоняются, потому что этот Xray такой конфиг не примет.
   - Перенеси и тесты из `LinksTest.java` (те же ключи c0–c12, json0/json1 и подписки). Каждый сгенерированный конфиг
     проверь настоящим Xray-core: `reference/android/validate_main.go` — это `go run` в папке Xray-библиотеки.
3. **Запуск.** Сделай аналог `XrayTransport.java`: start(key) → свободный порт, случайные логин/пароль, `startLoop(config)`,
   ожидание готовности порта; stop().
   - **Запуск не на главном потоке**: в Android это тормозило старт.
4. **Связь с Telegram.** Храни ключи отдельно, в своём хранилище приложения (не меняя формат `ProxyServerSettings`
   в TelegramCore). Активный ключ = прокси SOCKS5 `127.0.0.1:<порт>` с логином/паролем:
   - при включении ключа и при каждом старте приложения сначала запускай Xray, затем обновляй настройки прокси;
     см. `submodules/TelegramCore/Sources/Settings/ProxySettings.swift`, `updateProxySettingsInteractively`;
   - при выключении останавливай Xray и выключай прокси;
   - после возврата из фона проверь, что Xray жив, и при необходимости перезапусти.
5. **Интерфейс.** На экране прокси (`submodules/SettingsUI/Sources/Data and Storage/ProxyListSettingsController.swift`,
   `ProxyServerSettingsController.swift`) добавь «VPN-ключ»:
   - поле для ссылки `vless://…`, `vmess://…`, `trojan://…`, `ss://…` или `https://` (подписка);
   - кнопку «Вставить из буфера»;
   - список сохранённых ключей с именем из `#remarks`;
   - если подписка — понятное сообщение, сколько ключей добавлено и сколько пропущено.
   
   Тексты бери из Android: «VPN-ключ», «Ключ подписки добавлен», ошибки HTML/Happ/другой формат.

## Этап 4. Дизайн Nothing
Палитры и логика — в `reference/android/make_themes.py`. Перенеси на iOS:
- **Две встроенные темы**, «Nothing Light» и «Nothing Dark», по умолчанию; режим следует системе.
  Делай на основе `DefaultDayPresentationTheme.swift` и `DefaultDarkPresentationTheme.swift` (`submodules/TelegramPresentationData`)
  либо задай акцент и цвета по умолчанию в `PresentationThemeSettings`.
- **Цвета:**
  - светлая тема: фон белый/#F2F2F2, акцент **#D71921**, свои пузыри #141414 с белым текстом, чужие белые;
  - тёмная тема: фон **#000000**, акцент **#EB2B32**, пузыри #2E2E2E (свои) и #1A1A1A (чужие);
  - серые без синевы.
- **Учти уже найденные на Android проблемы:**
  - в тёмной теме невыбранные вкладки нижней панели должны быть красными, а не почти чёрными;
  - кнопка play/скачать в своих сообщениях — красный кружок с белым значком.
- **Обои чатов:** `resources/wallpapers/nothing_{light,dark}.png` (точечная сетка) по умолчанию для этих тем.
- **Шрифт** `dotgothic16.ttf` — только для заголовков навигации (как в Android). Подключи через `UIAppFonts` в Info.plist.

## Уведомления (сказать пользователю честно)
Push-уведомления Telegram на iPhone приходят только в официальное приложение: сервер Telegram шлёт их с ключом APNs
Telegram. У форка их не будет, а держать соединение в фоне iOS не даёт. Сообщения приходят, пока Пульсграм открыт.
Не обещай обратного.

## Установка на iPhone
- **Свой телефон:** Run из Xcode по кабелю. С платным аккаунтом подпись действует год.
- **Другие телефоны:** Ad Hoc (до 100 устройств, нужен UDID каждого) или TestFlight (App Store Connect).
  - Для TestFlight нужен `is_appstore_build` и профили дистрибуции под каждое расширение (образец имён —
    `build-system/fake-codesigning/profiles`), затем `Make.py build … --configuration=release_arm64` и загрузка
    через Transporter или `xcrun altool`.
  - Делай это только когда пользователь попросит.

## Обновление Telegram потом
Новый коммит релиза → `UPSTREAM_COMMIT`, затем `git rebase` ветки `pulsgram`. При конфликтах переноси правки по смыслу.
