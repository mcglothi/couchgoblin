package com.edde746.plezy.monitoring

internal class DelugeBackend(transport: ServiceHttp, connection: ServiceConnection, session: ServiceSession) : PendingDownloadBackend(session)
