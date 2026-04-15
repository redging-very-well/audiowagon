package en.redgwell.audiowagon.filestorage.usb.lowlevel

import java.io.IOException

class PipeException : IOException("EPIPE, endpoint seems to be stalled")
