package com.edde746.plezy.monitoring

internal class RTorrentBackend(transport: ServiceHttp, connection: ServiceConnection, session: ServiceSession) : PendingDownloadBackend(session)
