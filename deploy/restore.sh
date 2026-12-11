#!/bin/bash
set -e

ADMIN_USER="${SUDO_USER:-$USER}"
ADMIN_HOME=$(eval echo "~$ADMIN_USER")
ARCHIVE=$(ls -t backup_finsluzhenie_*.tar.gz 2>/dev/null | head -n 1)

if [ -z "$ARCHIVE" ]; then
    echo "Ошибка: рядом со скриптом не найден файл backup_finsluzhenie_ДАТА.tar.gz!"
    exit 1
fi

echo "=== 1. Устанавливаем Java, Nginx, Certbot, fail2ban, sudo и mc ==="
apt update && apt install -y openjdk-25-jre-headless nginx certbot python3-certbot-nginx fail2ban sudo mc

echo "=== 2. Настраиваем часовой пояс и 1 ГБ swap ==="
timedatectl set-timezone Europe/Moscow
if [ ! -f /swapfile ]; then
    fallocate -l 1G /swapfile
    chmod 600 /swapfile
    mkswap /swapfile
    swapon /swapfile
    echo '/swapfile none swap sw 0 0' >> /etc/fstab
fi

echo "=== 3. Создаём системного пользователя appuser ==="
id "appuser" &>/dev/null || useradd --system --no-create-home --shell /usr/sbin/nologin appuser

echo "=== 4. Распаковываем резервную копию $ARCHIVE ==="
tar -xzf "$ARCHIVE" -C /
rm -f /etc/nginx/sites-enabled/default

chown -R appuser:appuser /opt/finsluzhenie
chmod 750 /opt/finsluzhenie
[ -f /opt/finsluzhenie/finsluzhenie.db ] && chmod 600 /opt/finsluzhenie/finsluzhenie.db

if id "$ADMIN_USER" &>/dev/null && [ "$ADMIN_USER" != "root" ]; then
    usermod -aG sudo "$ADMIN_USER"
    chown -R "${ADMIN_USER}:${ADMIN_USER}" "$ADMIN_HOME"
fi

echo "=== 5. Запускаем приложение, Nginx и fail2ban ==="
systemctl daemon-reload
systemctl enable --now finsluzhenie
systemctl enable --now fail2ban
nginx -t && systemctl reload nginx

echo "=== Восстановление проекта завершено! ==="
systemctl status finsluzhenie --no-pager
