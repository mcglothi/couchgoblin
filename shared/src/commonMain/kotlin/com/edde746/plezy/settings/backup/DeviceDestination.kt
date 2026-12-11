package com.edde746.plezy.settings.backup

import kotlinx.io.buffered
import kotlinx.io.readByteArray
import kotlinx.io.files.FileSystem
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem

/** Fork: the app-private `backups` directory on this device. */
class DeviceDestination(
    directory: String,
    private val fileSystem: FileSystem = SystemFileSystem,
) : BackupDestination {
    override val kind = DestinationKind.DEVICE
    private val directory = Path(directory)

    override suspend fun check() {
        try {
            fileSystem.createDirectories(directory)
        } catch (e: Throwable) {
            throw BackupError.NotWritable()
        }
    }

    override suspend fun list(): List<SnapshotInfo> {
        check()
        return try {
            fileSystem.list(directory).mapNotNull { path ->
                val name = path.name
                SnapshotNames.parse(name, runCatching { fileSystem.metadataOrNull(path)?.size }.getOrNull())
            }.sortedByDescending { it.createdAt }
        } catch (e: BackupError) {
            throw e
        } catch (e: Throwable) {
            throw BackupError.Network(e)
        }
    }

    override suspend fun read(id: String): ByteArray {
        val path = file(id)
        try {
            if (!fileSystem.exists(path)) throw BackupError.NotFound()
            return fileSystem.source(path).buffered().use { it.readByteArray() }
        } catch (e: BackupError) {
            throw e
        } catch (e: Throwable) {
            throw BackupError.Invalid("Could not read snapshot")
        }
    }

    override suspend fun write(info: SnapshotInfo, bytes: ByteArray): SnapshotInfo {
        check()
        SnapshotNames.requireValid(info.id)
        val target = file(info.id)
        val temporary = Path(directory, ".${info.id}.tmp")
        try {
            fileSystem.sink(temporary).buffered().use { sink -> sink.write(bytes); sink.flush() }
            if (fileSystem.exists(target)) fileSystem.delete(target)
            fileSystem.atomicMove(temporary, target)
            return info.copy(sizeBytes = bytes.size.toLong())
        } catch (e: Throwable) {
            runCatching { if (fileSystem.exists(temporary)) fileSystem.delete(temporary) }
            throw BackupError.NotWritable()
        }
    }

    override suspend fun delete(id: String) {
        val path = file(id)
        try { if (fileSystem.exists(path)) fileSystem.delete(path) } catch (_: Throwable) { throw BackupError.NotWritable() }
    }

    private fun file(id: String): Path = Path(directory, SnapshotNames.requireValid(id))
}
