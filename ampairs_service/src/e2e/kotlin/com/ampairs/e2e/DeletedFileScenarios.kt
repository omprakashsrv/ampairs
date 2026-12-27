package com.ampairs.e2e

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse.BodyHandlers
import java.nio.file.Files
import java.nio.file.Path
import javax.imageio.ImageIO
import kotlin.streams.asSequence

/** A device sends a file again because it never got the answer, and meanwhile another device deleted it. */
class DeletedFileScenarios : RealApplication() {

    private val photo = Upload("photo.png", "image/png", png())
    private val template = Upload("bill.html", "text/html", "<html><body>Bill</body></html>".toByteArray())

    @Test
    fun `sending a deleted photo again succeeds and the photo stays deleted`() = staysDeleted("customer", photo)

    @Test
    fun `sending a deleted print template again succeeds and the template stays deleted`() = staysDeleted("print_template", template)

    private fun staysDeleted(type: String, file: Upload) {
        val shop = FileShop(baseUrl)
        val (record, id) = uid("REC") to uid("FIL")
        assertEquals(201, shop.upload(type, record, id, file).status)
        shop.delete(id)
        assertEquals(emptyList<Path>(), storedFiles(id))

        val again = shop.upload(type, record, id, file)

        assertEquals(201, again.status, again.body.toString())
        assertEquals(id, again.data["uid"].asString())
        assertFalse(again.data["active"].asBoolean())
        assertEquals(emptyList<String>(), shop.files(type, record))
        assertEquals(emptyList<Path>(), storedFiles(id), "nothing may be stored for a deleted file")
    }

    @Test
    fun `the same photo can be added again as a new file after it was deleted`() {
        val shop = FileShop(baseUrl)
        val (record, old, new) = Triple(uid("CUS"), uid("FIL"), uid("FIL"))
        shop.upload("customer", record, old, photo)
        shop.delete(old)

        val added = shop.upload("customer", record, new, photo)

        assertEquals(201, added.status, added.body.toString())
        assertEquals(new, added.data["uid"].asString())
        assertTrue(added.data["active"].asBoolean())
        assertEquals(listOf(new), shop.files("customer", record))
    }

    @Test
    fun `an id that belongs to a deleted file of another record or workspace is refused`() {
        val shop = FileShop(baseUrl)
        val (record, id) = uid("CUS") to uid("FIL")
        shop.upload("customer", record, id, photo)
        shop.delete(id)

        val attempts = mapOf(
            "another record" to shop.upload("customer", uid("CUS"), id, photo),
            "another kind of record" to shop.upload("product", record, id, photo),
            "another workspace" to FileShop(baseUrl).upload("customer", record, id, photo),
        )

        attempts.forEach { (who, answer) ->
            assertEquals(409, answer.status, "$who: ${answer.body}")
            assertTrue(answer.data.isMissingNode || answer.data.isNull, "$who: ${answer.body}")
        }
    }

    /** The server keeps uploads below its working directory. */
    private fun storedFiles(id: String): List<Path> {
        val storage = Path.of("storage")
        assertTrue(Files.isDirectory(storage), "uploads are expected in ${storage.toAbsolutePath()}")
        return Files.walk(storage).use { all -> all.asSequence().filter { id in it.fileName.toString() }.toList() }
    }

    private class Upload(val name: String, val contentType: String, val bytes: ByteArray)

    /** A new owner with a new workspace who uploads files the way the app does. */
    private class FileShop(private val baseUrl: String) {
        private val phone = "8" + uid("").takeLast(9)
        private val device = "phone-$phone"
        private val token: String
        private val workspace: String

        init {
            val anonymous = Device(baseUrl, device, token = null, workspace = null)
            val session = anonymous.post(
                "/auth/v1/init",
                mapOf("country_code" to 91, "phone" to phone, "device_id" to device, "device_type" to "Mobile", "platform" to "Android"),
            )
            token = anonymous.post(
                "/auth/v1/verify",
                mapOf("session_id" to session["session_id"].asString(), "otp" to "123456", "auth_mode" to "OTP", "device_id" to device),
            )["access_token"].asString()
            workspace = Device(baseUrl, device, token, workspace = null)
                .post("/workspace/v1/workspaces", mapOf("name" to "Photo Shop", "slug" to "photo-$phone"))["id"].asString()
        }

        private val signedIn = Device(baseUrl, device, token, workspace)

        fun files(type: String, record: String): List<String> =
            signedIn.get("/file/v1/images/$type/$record")["images"].toList().map { it["uid"].asString() }

        fun delete(id: String) = assertEquals(204, signedIn.request("DELETE", "/file/v1/images/$id").status)

        fun upload(type: String, record: String, id: String, file: Upload): Answer {
            val boundary = "ampairs-boundary"
            val head = "--$boundary\r\nContent-Disposition: form-data; name=\"uid\"\r\n\r\n$id\r\n" +
                "--$boundary\r\nContent-Disposition: form-data; name=\"file\"; filename=\"${file.name}\"\r\n" +
                "Content-Type: ${file.contentType}\r\n\r\n"
            val body = head.toByteArray() + file.bytes + "\r\n--$boundary--\r\n".toByteArray()
            val request = HttpRequest.newBuilder(URI("$baseUrl/file/v1/images/$type/$record"))
                .POST(HttpRequest.BodyPublishers.ofByteArray(body))
                .header("Content-Type", "multipart/form-data; boundary=$boundary")
                .header("X-Platform", "Android")
                .header("X-Device-ID", device)
                .header("Authorization", "Bearer $token")
                .header("X-Workspace-ID", workspace)
            val response = client.send(request.build(), BodyHandlers.ofString())
            val json: JsonNode = mapper.readTree(response.body().ifBlank { "{}" })
            return Answer(response.statusCode(), json)
        }
    }

    private companion object {
        val client: HttpClient = HttpClient.newHttpClient()
        val mapper: JsonMapper = JsonMapper.builder().build()

        fun png(): ByteArray = ByteArrayOutputStream()
            .also { ImageIO.write(BufferedImage(20, 20, BufferedImage.TYPE_INT_RGB), "png", it) }
            .toByteArray()
    }
}
