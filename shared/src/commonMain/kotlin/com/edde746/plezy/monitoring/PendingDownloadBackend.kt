package com.edde746.plezy.monitoring

internal abstract class PendingDownloadBackend(protected val session: ServiceSession) : DownloadBackend {
    override val capabilities = DownloadCapabilities()
    override suspend fun queue(): DownloadQueue = unavailable()
    override suspend fun setPaused(id: String?, paused: Boolean): Unit = unavailable()
    override suspend fun remove(id: String, deleteData: Boolean): Unit = unavailable()
    private fun unavailable(): Nothing {
        if (session.authFailed) throw ServiceException(ServiceFailure.AUTH)
        throw ServiceException(ServiceFailure.COMMAND)
    }
}
