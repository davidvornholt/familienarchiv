package io.github.davidvornholt.familienarchiv.archive

import android.content.Context
import android.os.Environment
import android.os.storage.StorageManager
import java.io.File

/** Looks for prepared archives at the top of every drive and one folder below. */
object ArchiveFinder {
    /** What is plugged in, apart from the archives on it. */
    enum class Drive { NONE, READABLE, UNREADABLE }

    private fun volumes(context: Context) = context.getSystemService(StorageManager::class.java).storageVolumes

    fun drive(context: Context): Drive {
        val states = volumes(context).filter { it.isRemovable }.map { it.state }
        return when {
            Environment.MEDIA_MOUNTED in states || Environment.MEDIA_MOUNTED_READ_ONLY in states -> Drive.READABLE
            Environment.MEDIA_UNMOUNTABLE in states || Environment.MEDIA_NOFS in states -> Drive.UNREADABLE
            else -> Drive.NONE
        }
    }

    fun find(context: Context): List<File> {
        val drives = volumes(context).mapNotNull { it.directory }
        return drives
            .flatMap { drive -> listOf(drive) + drive.listFiles().orEmpty().filter { it.isDirectory } }
            .filter { File(it, "${Archive.FOLDER}/katalog.json").isFile }
    }
}
