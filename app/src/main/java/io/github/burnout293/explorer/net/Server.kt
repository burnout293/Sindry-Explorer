package io.github.burnout293.explorer.net

import io.github.burnout293.explorer.files.Drive
import kotlinx.serialization.Serializable

enum class Protocol(val label: String, val port: Int) {
    SMB("Windows, NAS", 445), SFTP("SFTP", 22), FTP("FTP", 21), DAV("WebDAV", 443)
}

/** A shared folder or a server that the user added. */
@Serializable
data class Server(
    val id: String,
    val protocol: Protocol,
    val name: String,
    val host: String,
    val port: Int,
    val user: String = "",
    /** Encrypted by the phone: see Safe. */
    val secret: String = "",
    /** Where to start: a share, a folder. */
    val path: String = "",
    /** TLS, for FTP and WebDAV. */
    val secure: Boolean = false,
    /** Fingerprint of the server as first seen: another one later may be an impostor. */
    val print: String = "",
    /** Also listed with the clouds. */
    val cloud: Boolean = false,
) {
    /** [onPrint] is told the fingerprint of a server seen for the first time. */
    fun drive(password: String, onPrint: (String) -> Unit = {}): Drive = when (protocol) {
        Protocol.SMB -> SmbDrive(this, password)
        Protocol.SFTP -> SftpDrive(this, password, onPrint)
        Protocol.FTP -> FtpDrive(this, password)
        Protocol.DAV -> DavDrive(this, password)
    }

    val driveId get() = "net:$id"
}
