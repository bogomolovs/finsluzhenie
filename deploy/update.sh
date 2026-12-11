#!/bin/bash
set -e

ADMIN_USER="${SUDO_USER:-$USER}"
ADMIN_HOME=$(eval echo "~$ADMIN_USER")
NEW_JAR=$(ls -t "${ADMIN_HOME}"/finsluzhenie*.jar 2>/dev/null | head -n 1)

if [ -z "$NEW_JAR" ]; then
    echo "Ошибка: в ${ADMIN_HOME}/ не найден файл finsluzhenie*.jar!"
    exit 1
fi

echo "=== 1. Останавливаем службу finsluzhenie ==="
systemctl stop finsluzhenie

echo "=== 2. Сохраняем резервную копию предыдущего .jar ==="
if [ -f /opt/finsluzhenie/finsluzhenie.jar ]; then
    cp /opt/finsluzhenie/finsluzhenie.jar "${ADMIN_HOME}/finsluzhenie.jar.bak"
    chown "${ADMIN_USER}:${ADMIN_USER}" "${ADMIN_HOME}/finsluzhenie.jar.bak"
fi

echo "=== 3. Устанавливаем новую версию $NEW_JAR ==="
mv "$NEW_JAR" /opt/finsluzhenie/finsluzhenie.jar
chown appuser:appuser /opt/finsluzhenie/finsluzhenie.jar
chmod 644 /opt/finsluzhenie/finsluzhenie.jar

echo "=== 4. Запускаем службу finsluzhenie ==="
systemctl start finsluzhenie

echo "=== Обновление приложения завершено! ==="
systemctl status finsluzhenie --no-pager
