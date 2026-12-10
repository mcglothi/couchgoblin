package com.edde746.plezy.monitoring

internal class QBittorrentBackend(transport: ServiceHttp, connection: ServiceConnection, session: ServiceSession) : PendingDownloadBackend(session)
