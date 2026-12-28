package io.infomenarik.studio.data

import android.content.Context
import org.json.JSONObject
import java.io.File

class ProjectStore(context: Context) {
    private val dir: File = File(context.filesDir, "projects").apply { mkdirs() }

    fun list(): List<Project> {
        val files = dir.listFiles { file -> file.isFile && file.extension == "json" } ?: return emptyList()
        return files.mapNotNull { file ->
            runCatching { Project.fromJson(JSONObject(file.readText())) }.getOrNull()
        }.sortedByDescending { it.updatedAt }
    }

    fun save(project: Project) {
        dir.mkdirs()
        val target = File(dir, project.id + ".json")
        val tmp = File(dir, project.id + ".json.tmp")
        tmp.writeText(project.toJson().toString())
        if (!tmp.renameTo(target)) {
            target.writeText(tmp.readText())
            tmp.delete()
        }
    }

    fun delete(project: Project) {
        File(dir, project.id + ".json").delete()
        audioFile(project.id, 1).delete()
        audioFile(project.id, 2).delete()
    }

    fun audioFile(id: String, batch: Int = 1): File =
        File(dir, if (batch == 2) "$id-batch2.wav" else "$id.wav")
}
