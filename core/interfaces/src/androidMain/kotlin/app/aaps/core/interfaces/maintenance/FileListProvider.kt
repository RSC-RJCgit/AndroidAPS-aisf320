package app.aaps.core.interfaces.maintenance

import androidx.documentfile.provider.DocumentFile
import app.aaps.core.interfaces.rx.weardata.CwfFile
import java.io.File

interface FileListProvider : PrefsFileInfo {

    val resultPath: File

    /** Documents/AAPS/aapsLogs. AutoISF history files are written in a subfolder per phone. */
    val aapsLogsPath: File
    fun ensureAapsLogsDirExists(): File

    fun ensurePreferenceDirExists(): DocumentFile?
    fun ensureExportDirExists(): DocumentFile?
    fun ensureTempDirExists(): DocumentFile?
    fun ensureExtraDirExists(): DocumentFile?

    /** True when [filename] is in the extra folder. Uses the saved folder, then the real file path. */
    fun extraFileExists(filename: String): Boolean

    /**
     * The name for a new settings file, for example `2026-12-20_103351_full.json`. Getting the name
     * creates nothing: [newPreferenceFile] creates the file.
     */
    fun newPreferenceFileName(): String

    /** Creates the empty settings file [name], from [newPreferenceFileName]. Null if the folder cannot be written. */
    fun newPreferenceFile(name: String): DocumentFile?
    fun newExportCsvFile(): DocumentFile?
    fun newCwfFile(filename: String, withDate: Boolean = true): DocumentFile?

    fun ensureResultDirExists(): File
    fun newResultFile(): File
    fun listCustomWatchfaceFiles(): MutableList<CwfFile>
    fun checkMetadata(metadata: Map<PrefsMetadataKey, PrefMetadata>): Map<PrefsMetadataKey, PrefMetadata>
}