package com.self.toolbox

// Pure labels retained for v1 contract regression tests.
internal fun CloudState.syncSummary(): String = when {
    error != null -> "同步暂停"
    failed.isNotEmpty() -> failed.joinToString("、") { it.title } + "同步未完成"
    changes.isNotEmpty() -> "有更改待同步"
    rows.none { it.enabled } -> "已连接，尚未开启同步"
    rows.any { it.enabled && it.success == 0L } -> "等待首次同步"
    dotPending -> "数据已同步，Dot 收件箱待重试"
    pendingExports.isNotEmpty() -> "数据已同步，云盘明细待更新"
    else -> "已连接，自动同步已开启"
}

internal fun CloudState.accountCaption(): String? = when {
    !connected || needsLogin -> null
    else -> accountEmail ?: "邮箱暂不可用"
}

internal fun CloudState.shortStatus(): String = when {
    busy != null -> if (busy == "正在登录") "登录中" else "同步中"
    needsLogin -> "需登录"
    needsRetry -> "需重试"
    !connected -> "未连接"
    switching || review -> "待确认"
    rows.none { it.enabled } -> "未开启"
    changes.isNotEmpty() || rows.any { it.enabled && it.success == 0L } -> "待同步"
    pendingExports.isNotEmpty() -> "待处理"
    else -> "已同步"
}
