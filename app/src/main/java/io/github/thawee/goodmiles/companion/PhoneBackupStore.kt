package io.github.thawee.goodmiles.companion

import android.content.Context
import java.io.File

/** A completed directory rename activates both the restored files and their separate preferences. */
internal class PhoneBackupStore(private val context: Context) {
    private val destination = File(context.filesDir, PhoneBackup.restored)
    val directory = if (destination.isDirectory) destination else context.filesDir

    private fun preferences(group: String, restored: Boolean = directory == destination) =
        context.getSharedPreferences(if (restored) "restored_$group" else group, Context.MODE_PRIVATE)

    val phone = preferences("goodmiles_companion")
    val camp = preferences("camp_insights")

    fun export(): ByteArray {
        val records = PhoneBackup.documents.mapNotNull { name ->
            val file = File(directory, name)
            val previous = File(directory, "$name.previous")
            if (file.exists() || previous.exists()) {
                name to requireNotNull(LocalDocuments(::validatePhoneDocument).read(file))
            } else null
        }.toMap().toMutableMap()
        val rows = PlannerDb.open(context).trips().load()
        if (rows.isNotEmpty()) {
            records["planner-library.json"] = exportLibrary(rows)
            records["trip-plan.json"] = rows.single { it.state == "Active" }.json
        }
        val settings = phone.all.filterKeys { it in PhoneBackup.phoneKeys } +
            camp.all.filterKeys { it in PhoneBackup.campKeys }
        return PhoneBackup(records, settings.mapValues { requireNotNull(it.value) }).encode()
    }

    fun isEmpty() = !destination.exists() && phone.all.isEmpty() && camp.all.isEmpty() &&
        context.filesDir.list()?.none { it.endsWith(".json") || it.contains(".json.") } == true

    fun restore(backup: PhoneBackup) {
        check(isEmpty())
        backup.install(context.filesDir) { values ->
            for ((group, keys) in listOf("goodmiles_companion" to PhoneBackup.phoneKeys, "camp_insights" to PhoneBackup.campKeys)) {
                val editor = preferences(group, restored = true).edit().clear()
                values.filterKeys { it in keys }.forEach { (key, value) ->
                    when (value) {
                        is Boolean -> editor.putBoolean(key, value)
                        is String -> editor.putString(key, value)
                        is Number -> editor.putFloat(key, value.toFloat())
                    }
                }
                check(editor.commit())
            }
        }
    }
}
