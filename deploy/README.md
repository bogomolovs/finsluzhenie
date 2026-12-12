# Руководство по развёртыванию (Deployment Guide)

Инструкция описывает развёртывание системы оперативного финансового учёта **ФинСлужение (v2.1.0)** в production-среде на Linux-сервере (Ubuntu Server 22.04 / 24.04 LTS или Debian 12) с использованием **systemd** и обратного прокси **Nginx** (HTTPS).

---

## 1. Рекомендуемая инфраструктура и системные требования

Проект спроектирован как автономное монолитное веб-приложение со встроенным сервером приложений (Embedded Tomcat) и локальной шифруемой базой данных **SQLite (в режиме WAL)**.

**Оптимальный вариант размещения — виртуальный выделенный сервер (VPS/VDS):**
* **Независимость и низкая стоимость владения:** приложение не требует внешних управляемых СУБД (PostgreSQL/MySQL) или отдельного контейнера сервлетов, поэтому уверенно работает даже на бюджетных тарифах VPS начального уровня.
* **Полный контроль над безопасностью и данными:** файл зашифрованной базы данных и резервные копии хранятся локально на диске сервера с разграничением прав на уровне ОС, без передачи финансовых данных во внешние облачные базы.
* **Предсказуемая производительность:** отсутствие сетевых задержек между Java-приложением и SQLite обеспечивает мгновенный отклик журнала и агрегирующих SQL-отчётов.

**Системные требования к VPS:**
* **Конфигурация:** от 1 vCPU, 1 GB RAM (рекомендуется настроить Swap-файл 1–2 GB), 10 GB NVMe/SSD
* **ОС:** Ubuntu Server 22.04 / 24.04 LTS или Debian 12+
* **Java:** OpenJDK 17 LTS (или новее)
* **Сборка (на локальной машине или CI):** Apache Maven 3.9+
* **Веб-сервер / Reverse Proxy:** Nginx + Certbot (Let's Encrypt SSL)

---

## 2. Сборка исполняемого JAR-файла

Выполните чистую сборку проекта на локальной машине разработки (или сервере сборки):

```bash
mvn clean package -DskipTests
```

В результате в каталоге `target/` будет сформирован готовый пакет `finsluzhenie-2.1.0.jar`.

---

## 3. Подготовка сервера и каталогов

**3.1. Установите OpenJDK и Nginx:**
```bash
sudo apt update && sudo apt install -y openjdk-17-jre-headless nginx certbot python3-certbot-nginx
```

**3.2. Создайте системного пользователя `appuser` (без права интерактивного входа) и рабочий каталог:**
```bash
sudo useradd --system --no-create-home --shell /usr/sbin/nologin appuser
sudo mkdir -p /opt/finsluzhenie/logs
sudo chown -R appuser:appuser /opt/finsluzhenie
sudo chmod 750 /opt/finsluzhenie
```

**3.3. Загрузите собранный `finsluzhenie-2.1.0.jar` в каталог `/opt/finsluzhenie/finsluzhenie.jar`:**
```bash
sudo chown appuser:appuser /opt/finsluzhenie/finsluzhenie.jar
sudo chmod 644 /opt/finsluzhenie/finsluzhenie.jar
```

---

## 4. Настройка переменных окружения и инициализация БД

Скопируйте шаблон `deploy/finsluzhenie.env.example` в `/etc/finsluzhenie.env` и заполните его своими значениями:

```bash
sudo cp finsluzhenie.env.example /etc/finsluzhenie.env
sudo nano /etc/finsluzhenie.env
```

Содержимое `/etc/finsluzhenie.env`:

```ini
# Ключ шифрования файла базы данных SQLite и AES-256 резервных копий
APP_DB_ENCRYPTION_KEY=Задайте_Сложный_Уникальный_Ключ_Шифрования_БД

# Учётные данные первого администратора-кассира (используются только при первом запуске на пустой БД)
APP_AUTH_USERNAME=admin
APP_AUTH_PASSWORD=Задайте_Надёжный_Пароль_Кассира

# Секретный ключ криптографической подписи cookie «Запомнить меня»
# Требования: длина от 24 до 32 символов, только ASCII (латинские буквы и цифры без спецсимволов)
APP_REMEMBER_ME_KEY=ExampleRememberMeKey2026Secure99
```

Ограничьте права доступа к файлу с секретами:

```bash
sudo chmod 600 /etc/finsluzhenie.env
sudo chown root:root /etc/finsluzhenie.env
```

> **Как происходит первый запуск на пустой базе данных:**
> При отсутствии файла БД в `/opt/finsluzhenie/` приложение автоматически создаёт зашифрованный файл SQLite, разворачивает таблицы схемы `v5` и через компонент `DataInitializer` регистрирует первого пользователя с ролью **Кассир (`CASHIER`)** на основе `APP_AUTH_USERNAME` и `APP_AUTH_PASSWORD` (пароль сохраняется в виде BCrypt-хеша). При последующих запусках или после восстановления из резервной копии учётные записи берутся непосредственно из таблицы `app_users`.

---

## 5. Настройка фоновой службы (`systemd`)

Создайте юнит-файл службы `/etc/systemd/system/finsluzhenie.service`:

```bash
sudo nano /etc/systemd/system/finsluzhenie.service
```

Вставьте конфигурацию с ограничением памяти JVM (оптимально для VPS с 1 GB RAM) и привязкой только к локальному интерфейсу `127.0.0.1`:

```ini
[Unit]
Description=FinSluzhenie Financial Accounting Service
After=network.target

[Service]
Type=simple
User=appuser
Group=appuser
WorkingDirectory=/opt/finsluzhenie
EnvironmentFile=/etc/finsluzhenie.env

ExecStart=/usr/bin/java -Xms128m -Xmx512m -XX:+UseSerialGC \
  -Dserver.address=127.0.0.1 \
  -Dserver.port=8080 \
  -jar /opt/finsluzhenie/finsluzhenie.jar

SuccessExitStatus=143
Restart=always
RestartSec=10

[Install]
WantedBy=multi-user.target
```

Активируйте и запустите службу (простого копирования файла в `/etc/systemd/system/` недостаточно — службу нужно зарегистрировать в автозагрузке ОС):

```bash
# 1. Перечитать конфигурацию systemd, чтобы система увидела новый файл службы
sudo systemctl daemon-reload

# 2. Добавить службу в автозагрузку при старте сервера и сразу запустить её
sudo systemctl enable --now finsluzhenie

# 3. Проверить статус работы службы
sudo systemctl status finsluzhenie
```
---

## 6. Настройка обратного прокси `Nginx`, заглушки обслуживания и HTTPS

**6.1. Создайте страницу-заглушку `/var/www/html/maintenance.html`:**

Чтобы пользователи при кратковременном перезапуске Java-сервиса видели аккуратное уведомление вместо системной ошибки `502 Bad Gateway`, создайте файл заглушки:

```bash
sudo nano /var/www/html/maintenance.html
```

Пример содержимого:

```html
<!DOCTYPE html>
<html lang="ru">
<head>
    <meta charset="UTF-8">
    <meta name="viewport" content="width=device-width, initial-scale=1.0">
    <title>Техническое обслуживание — ФинСлужение</title>
    <style>
        body { font-family: -apple-system, BlinkMacSystemFont, "Segoe UI", Roboto, sans-serif; background: #f1f5f9; color: #1e293b; display: flex; justify-content: center; align-items: center; height: 100vh; margin: 0; }
        .box { background: #fff; padding: 32px 36px; border-radius: 12px; box-shadow: 0 4px 16px rgba(0,0,0,0.08); text-align: center; max-width: 420px; border: 1px solid #cbd5e1; }
        h2 { margin: 0 0 12px; font-size: 20px; }
        p { margin: 0; color: #64748b; font-size: 14px; line-height: 1.5; }
    </style>
</head>
<body>
    <div class="box">
        <h2>Идёт обновление системы</h2>
        <p>Сервис временно перезапускается. Пожалуйста, обновите страницу через 10–15 секунд.</p>
    </div>
</body>
</html>
```

**6.2. Создайте конфигурацию виртуального хоста `/etc/nginx/sites-available/finsluzhenie`:**

Можно скопировать готовый обезличенный шаблон `deploy/nginx.conf` и заменить `example.com` на ваш реальный домен:

```nginx
# Блокировка прямых обращений по IP-адресу сервера (защита от сканеров)
server {
    listen 80 default_server;
    listen [::]:80 default_server;
    server_name _;
    return 444;
}

# Основной виртуальный хост приложения
server {
    listen 80;
    server_name example.com https://example.com;

    # Максимальный размер загружаемых файлов (резервные копии ZIP и SQL-скрипты)
    client_max_body_size 50M;

    # Страница-заглушка при перезапуске или недоступности backend-сервиса
    error_page 502 503 504 /maintenance.html;
    location = /maintenance.html {
        root /var/www/html;
        internal;
    }

    location / {
        proxy_pass http://127.0.0.1:8080;
        proxy_http_version 1.1;
        proxy_set_header Host \$host;
        proxy_set_header X-Real-IP \$remote_addr;
        proxy_set_header X-Forwarded-For \$proxy_add_x_forwarded_for;
        proxy_set_header X-Forwarded-Proto \$scheme;
    }
}
```

**6.3. Включите сайт, проверьте конфигурацию Nginx и выпустите бесплатный SSL-сертификат Let's Encrypt:**

```bash
sudo ln -s /etc/nginx/sites-available/finsluzhenie /etc/nginx/sites-enabled/
sudo rm -f /etc/nginx/sites-enabled/default
sudo nginx -t && sudo systemctl reload nginx
sudo certbot --nginx -d example.com -d https://example.com
```

---

## 7. Проверка после запуска

* **7.1. Проверка входа и версий:** откройте `https://example.com` в браузере и войдите с логином и паролем из `/etc/finsluzhenie.env`. Убедитесь, что в разделе обслуживания отображается версия ПО `v2.1.0` и схема БД `v6`.
* **7.2. Резервное копирование БД:** сразу после настройки справочников скачайте зашифрованный ZIP-архив базы через встроенный модуль резервного копирования в веб-интерфейсе.

---

## 8. Скрипты обслуживания, обновления и аварийного восстановления

В каталоге `deploy/` находятся готовые bash-скрипты для автоматизации рутинных операций на VPS (запускаются от имени администратора через `sudo`):

| Скрипт | Назначение |
| :--- | :--- |
| `deploy/update.sh` | Безопасное обновление JAR-файла без потери данных и настроек |
| `deploy/make_backup.sh` | Полный снимок сервера (БД, приложение, Nginx, SSL, fail2ban, `.env`, SSH-ключи) |
| `deploy/restore.sh` | Развёртывание сервера «с нуля» на чистом VPS из созданного архива |

### Порядок работы со скриптами

**8.1. Подготовка скриптов на сервере (однократно):**
```bash
chmod +x update.sh make_backup.sh restore.sh
```

**8.2. Обновление приложения на новую версию (`update.sh`):**
* Загрузите новый собранный файл `finsluzhenie-x.y.z.jar` в домашний каталог пользователя на сервере (`~/`).
* Выполните команду:
  ```bash
  sudo ./update.sh
  ```
* Скрипт остановит службу `finsluzhenie`, сохранит резервную копию предыдущего пакета в `~/finsluzhenie.jar.bak`, установит новую версию с правами системного пользователя `appuser` и запустит сервис.

**8.3. Создание полной резервной копии сервера (`make_backup.sh`):**
```bash
sudo ./make_backup.sh
```
* Скрипт кратковременно останавливает службу (для консистентности WAL-файлов SQLite), упаковывает каталог `/opt/finsluzhenie`, конфигурации Nginx, сертификаты Let's Encrypt, правила `fail2ban`, файл секретов `/etc/finsluzhenie.env`, заглушку `/var/www/html` и SSH-ключи в архив `~/backup_finsluzhenie_ГГГГ-ММ-ДД.tar.gz`, после чего запускает приложение обратно. Полученный архив рекомендуется скачать на локальный носитель.

**8.4. Миграция или восстановление на новом VPS (`restore.sh`):**
* Скопируйте `restore.sh` и файл `backup_finsluzhenie_ГГГГ-ММ-ДД.tar.gz` в один каталог на чистом сервере (Ubuntu/Debian) и запустите:
  ```bash
  sudo ./restore.sh
  ```
* Скрипт автоматически установит Java, Nginx, Certbot и `fail2ban`, настроит часовой пояс и Swap-файл, создаст системного пользователя `appuser`, восстановит все файлы и запустит сервисы.
