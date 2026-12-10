package com.edde746.plezy.monitoring

internal class NzbGetBackend(transport: ServiceHttp, connection: ServiceConnection, session: ServiceSession) : PendingDownloadBackend(session)
