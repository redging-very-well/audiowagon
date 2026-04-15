package en.redgwell.audiowagon.filestorage.data

import android.net.Uri
import en.redgwell.audiowagon.filestorage.FileLike
import java.util.*

data class PlaylistFile(override val uri: Uri = Uri.EMPTY): FileLike {
    override var lastModifiedDate: Date = Date(0)
}
