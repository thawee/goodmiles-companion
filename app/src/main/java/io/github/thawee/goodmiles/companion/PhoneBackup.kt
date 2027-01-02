package io.github.thawee.goodmiles.companion

import java.io.File
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest

/** Only portable, user-owned records. Never carry pairing URLs, remote caches or a running service. */
internal data class PhoneBackup(val files: Map<String, String>, val settings: Map<String, Any>) {
    init {
        require(files.isNotEmpty() || settings.isNotEmpty())
        files.forEach { (name, text) ->
            require(name in documents && validatePhoneDocument(File(name), text))
            when (name) {
                "trip-queue.json" -> require(SimpleJson.parseArray(text).all { it is Map<*, *> && it["name"] is String })
                "campsite-diary.json" -> require(CampNotebookCodec.decodeDiary(text).size == SimpleJson.parseArray(text).size)
                "ble-devices.json" -> require(SimpleJson.parseArray(text).all {
                    it is Map<*, *> && !(it["address"] as? String).isNullOrBlank() && BleCampKind.fromWire(it["kind"] as? String) != null
                })
                "planner-library.json" -> importLibrary(text)
                "places-notebook.json" -> PlacesNotebookCodec.decode(text)
                "trip-plan.json" -> require(TripPlanCodec.decode(text).stops.size == (SimpleJson.parseObject(text)["stops"] as? List<*>)?.size)
                "packing-checklist.json" -> {
                    val data = SimpleJson.parseObject(text)
                    require((data["items"] as? List<*>)?.all { it is String } == true)
                    require("packed" !in data || (data["packed"] as? List<*>)?.all { it is String } == true)
                }
                "phone-van-logbook.json" -> {
                    val data = SimpleJson.parseObject(text)
                    val logbook = VanLoggerCodec.decodeLogbook(text)
                    require((data["fillUps"] as? List<*>)?.size == logbook.fillUps.size)
                    require("services" !in data || (data["services"] as? List<*>)?.size == logbook.services.size)
                    require("expenses" !in data || (data["expenses"] as? List<*>)?.size == logbook.expenses.size)
                }
            }
        }
        settings.forEach { (name, value) ->
            require(when (name) {
                "ble_watch_enabled", "trip_plan_dirty" -> value is Boolean
                "diesel_price_thb" -> value is Number && value.toFloat().isFinite()
                "daily_water_litres" -> value is String && value.toDouble().let { it.isFinite() && it > 0 }
                "parked_pin" -> value is String && SimpleJson.parseObject(value).let {
                    it["latitude"] is Number && it["longitude"] is Number
                }
                "overnight" -> value is String && SimpleJson.parseObject(value)["batteries"] is List<*>
                else -> false
            })
        }
    }

    fun encode(): ByteArray {
        val payload = SimpleJson.encode(mapOf("version" to 1, "files" to files, "settings" to settings))
        return SimpleJson.encode(mapOf("payload" to payload, "sha256" to digest(payload)))
            .toByteArray().also { require(it.size <= limit) }
    }

    // Publish all files in one rename, after settings have been saved in an inactive namespace.
    fun install(root: File, saveSettings: (Map<String, Any>) -> Unit) {
        val destination = File(root, restored)
        check(!destination.exists() && documents.none { File(root, it).exists() })
        val staging = Files.createTempDirectory(root.toPath(), ".restore-").toFile()
        try {
            files.forEach { (name, data) -> replaceAtomically(File(staging, name), data) }
            saveSettings(settings)
            Files.move(staging.toPath(), destination.toPath(), StandardCopyOption.ATOMIC_MOVE)
        } finally {
            staging.deleteRecursively()
        }
    }

    companion object {
        const val restored = "restored-records"
        private const val limit = 8 * 1024 * 1024
        val documents = setOf("planner-library.json", "places-notebook.json", "trip-plan.json", "trip-queue.json", "ble-devices.json",
            "phone-van-logbook.json", "packing-checklist.json", "campsite-diary.json")
        val phoneKeys = setOf("ble_watch_enabled", "diesel_price_thb", "parked_pin", "trip_plan_dirty")
        val campKeys = setOf("daily_water_litres", "overnight")

        private fun digest(payload: String) = MessageDigest.getInstance("SHA-256")
            .digest(payload.toByteArray()).joinToString("") { "%02x".format(it) }

        fun read(input: InputStream): PhoneBackup {
            val buffer = ByteArray(8192)
            val data = java.io.ByteArrayOutputStream()
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                require(count > 0 && count <= limit - data.size())
                data.write(buffer, 0, count)
            }
            val envelope = SimpleJson.parseObject(data.toString("UTF-8"))
            val payload = envelope["payload"] as String
            require(digest(payload) == envelope["sha256"])
            val body = SimpleJson.parseObject(payload)
            require(body["version"] == 1L)
            val files = (body["files"] as Map<*, *>).entries.associate { it.key as String to it.value as String }
            val settings = (body["settings"] as Map<*, *>).entries.associate { it.key as String to requireNotNull(it.value) }
            return PhoneBackup(files, settings)
        }
    }
}
