package com.edde746.plezy.settings.backup

actual val smbSupported: Boolean = false

internal actual fun platformSmbClient(host: String, share: String, folder: String, domain: String, username: String, password: String): SmbClient? = null
