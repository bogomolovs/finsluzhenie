#!/bin/bash
set -e

# Имя администратора сервера (владельца домашнего каталога, куда сохраняется архив)
ADMIN_USER="${SUDO_USER:-$USER}"
ADMIN_HOME=$(eval echo "~$ADMIN_USER")
DATE=$(date +%F)
ARCHIVE="${ADMIN_HOME}/backup_finsluzhenie_${DATE}.tar.gz"

echo "=== 1. Останавливаем службу finsluzhenie для целостности базы ==="
systemctl stop finsluzhenie

echo "=== 2. Упаковываем приложение, настройки Nginx, SSL-сертификаты, fail2ban, ключи и .env ==="
tar -czf "$ARCHIVE" \
    /opt/finsluzhenie \
    /etc/nginx \
    /etc/letsencrypt \
    /etc/systemd/system/finsluzhenie.service \
    /etc/finsluzhenie.env \
    /etc/fail2ban/jail.local \
    /var/www/html \
    /root/.ssh \
    "${ADMIN_HOME}/.ssh"

echo "=== 3. Запускаем службу finsluzhenie обратно ==="
systemctl start finsluzhenie

chown "${ADMIN_USER}:${ADMIN_USER}" "$ARCHIVE"
echo "=== Готово! Создан архив: $ARCHIVE ==="
ls -lh "$ARCHIVE"
