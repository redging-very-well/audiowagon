package en.redgwell.audiowagon.log

import en.redgwell.audiowagon.enums.LogLevel

data class LogData(
    val level: LogLevel,
    val tag: String? = null,
    var msg: String,
    val stackTrace: String? = null,
    var timestamp: String? = null,
    var timestampMonotonic: Long? = null,
    var threadID: Int? = null,
    var processID: Int? = null
)
