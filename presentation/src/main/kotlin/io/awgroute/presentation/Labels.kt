package io.awgroute.presentation

import io.awgroute.domain.*

val Failure.message get() = when (this) {
    Failure.SHUTDOWN -> "Не удалось завершить сеанс VPN"
    Failure.PERMISSION -> "Нет разрешения на VPN"
    Failure.STORAGE -> "Не удалось открыть хранилище"
    Failure.PROFILE -> "Движок отклонил профиль или правила"
    Failure.UNSUPPORTED -> "Движок недоступен для этого устройства"
    Failure.CERTIFICATE -> "Не удалось проверить сертификат сервера правил"
    Failure.RULE_URL -> "Проверьте ссылку на набор правил"
    Failure.INVALID_RULES -> "Не удалось прочитать набор правил"
    Failure.INTERFACE -> "Не удалось создать интерфейс VPN"
    Failure.NETWORK -> "Сетевая ошибка при запуске"
    Failure.ENGINE -> "Сбой VPN-движка"
    Failure.PEER_TIMEOUT -> "Сервер не отвечает"
}

val Tunnel.label get() = when (this) {
    is Tunnel.Active -> when (contact) {
        Contact.PARTIAL -> "Часть пиров недоступна"
        Contact.RECENT -> "VPN включён"
        Contact.WAITING -> "Ждём ответ"
        Contact.CHECKING -> "Проверка сети…"
        Contact.OFFLINE -> "Ждём сеть"
        Contact.QUIET -> "Нет активности"
    }
    Tunnel.WaitingNetwork -> "Ждём сеть"
    is Tunnel.Blocked -> "Трафик заблокирован"
    Tunnel.Off -> "Отключено"
    Tunnel.Starting -> "Подключение…"
    Tunnel.Stopping -> "Отключение…"
    is Tunnel.Retrying -> "Переподключение"
    is Tunnel.Failed -> "Ошибка VPN"
}

val Tunnel.title get() = when {
    confirmed && this is Tunnel.Active && protection == Protection.LOCKDOWN -> "VPN с блокировкой"
    confirmed && managed -> "Постоянная VPN"
    confirmed || this is Tunnel.Active && contact == Contact.QUIET -> "Туннель включён"
    this is Tunnel.Active && contact == Contact.WAITING -> "Ожидание сервера"
    else -> label
}

val Tunnel.detail: String? get() = when (this) {
    is Tunnel.Retrying -> "${reason.message} · пауза ${seconds} с"
    is Tunnel.Blocked -> "${reason.message}. Исправьте настройки или отключите VPN"
    Tunnel.WaitingNetwork -> "Повторим подключение при появлении сети"
    is Tunnel.Failed -> reason.message
    is Tunnel.Active -> when (contact) {
        Contact.PARTIAL -> "Один или несколько пиров не отвечают"
        Contact.RECENT -> null
        Contact.OFFLINE -> "Продолжим, когда сеть станет доступна"
        Contact.CHECKING -> "Проверяем ответ сервера"
        Contact.WAITING -> "VPN запущен · ответа пока нет"
        Contact.QUIET -> "Более 3 минут без входящих данных"
    }
    Tunnel.Starting -> "Настраиваем маршруты"
    Tunnel.Stopping -> "Завершаем сеанс"
    Tunnel.Off -> null
}

fun Diagnostic.description(now: Long): String {
    val seconds = ((now - elapsedMs) / 1000).coerceAtLeast(0)
    val age = if (seconds < 60) "$seconds с" else "${seconds / 60} мин"
    val title = when (event) {
        Event.BLOCK -> "Трафик заблокирован"
        Event.PARTIAL -> "Часть пиров не отвечает"
        Event.ROLLBACK -> "Возврат к прежней конфигурации"
        Event.START -> "Запуск"
        Event.ONLINE -> "Сервер ответил"
        Event.OFFLINE -> "Ожидание сети"
        Event.CHECK -> "Проверка связи"
        Event.RECOVER -> "Восстановление соединения"
        Event.RETRY -> "Повтор через $retrySeconds с"
        Event.STOP -> "Остановлено"
        Event.FAILURE -> "Ошибка"
    }
    return "$age назад  ·  $title" + (reason?.let { "  ·  ${it.message}" } ?: "")
}
