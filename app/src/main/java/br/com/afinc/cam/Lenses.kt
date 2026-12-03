package br.com.afinc.cam

import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CameraMetadata
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.atan

/** Uma camera que o aparelho expoe. kind: main | ultra | tele | macro | back | front | external */
data class Lens(val id: String, val kind: String, val label: String, val front: Boolean, val fov: Double, val megapixels: Double)

/**
 * Descobre as cameras do aparelho em vez de assumir ids fixos. Cada fabricante numera de um jeito e
 * repete a mesma lente em ids "logicos"; aqui as repetidas saem e cada lente ganha um nome pelo que ela e.
 */
object Lenses {
    private class Raw(val id: String, val facing: Int, val focal: Float, val fov: Double, val mp: Double, val logical: Boolean)

    fun discover(cm: CameraManager): List<Lens> {
        val raws = ArrayList<Raw>()
        // Lista publica + cameras fisicas das logicas + ids nao anunciados: varios fabricantes (Xiaomi, por
        // exemplo) so listam principal e frontal, mas a ultrawide e a macro abrem pelo id.
        val ids = LinkedHashSet<String>()
        try { ids.addAll(cm.cameraIdList) } catch (err: Exception) { Diag.e(err) }
        for (id in ids.toList()) try {
            if (android.os.Build.VERSION.SDK_INT >= 28) ids.addAll(cm.getCameraCharacteristics(id).physicalCameraIds)
        } catch (err: Exception) { Diag.e(err) }
        for (n in 0..15) ids.add(n.toString())
        for (id in ids) {
            try {
                val c = cm.getCameraCharacteristics(id)
                val caps = c.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES) ?: IntArray(0)
                // sensores so de profundidade nao servem de camera
                if (!caps.contains(CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_BACKWARD_COMPATIBLE)) continue
                val facing = c.get(CameraCharacteristics.LENS_FACING) ?: continue
                val focal = c.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.firstOrNull() ?: 0f
                val size = c.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE)
                val fov = if (size != null && focal > 0f) Math.toDegrees(2.0 * atan(size.width / (2.0 * focal))) else 0.0
                val px = c.get(CameraCharacteristics.SENSOR_INFO_PIXEL_ARRAY_SIZE)
                val mp = if (px != null) px.width.toDouble() * px.height / 1e6 else 0.0
                val logical = caps.contains(CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_LOGICAL_MULTI_CAMERA)
                raws.add(Raw(id, facing, focal, fov, mp, logical))
            } catch (_: Exception) {
                // esperado: a maioria dos numeros testados nao existe no aparelho
            }
        }
        Diag.i("lentes: ids que responderam: " + raws.joinToString(" ") { it.id })
        // mesma lente repetida (id logico ou apelido): fica a fisica de menor id
        val unique = raws.groupBy { Triple(it.facing, Math.round(it.focal * 100), Math.round(it.mp)) }
            .map { (_, g) -> g.sortedWith(compareBy<Raw>({ it.logical }, { it.id.toIntOrNull() ?: 999 })).first() }

        val out = ArrayList<Lens>()
        val backs = unique.filter { it.facing == CameraMetadata.LENS_FACING_BACK }
        val main = backs.maxWithOrNull(compareBy<Raw>({ it.mp }, { -(it.id.toIntOrNull() ?: 999) }))
        var extra = 1
        for (r in backs.sortedBy { it.id.toIntOrNull() ?: 999 }) {
            val kind = when {
                r === main -> "main"
                main != null && main.fov > 0 && r.fov > main.fov * 1.15 -> "ultra"
                main != null && main.fov > 0 && r.fov > 0 && r.fov < main.fov * 0.7 -> "tele"
                r.mp <= 5.5 -> "macro"
                else -> "back"
            }
            val label = when (kind) {
                "main" -> "Principal"; "ultra" -> "Ultrawide"; "tele" -> "Tele"; "macro" -> "Macro"
                else -> "Traseira ${++extra}"
            }
            out.add(Lens(r.id, kind, label, false, r.fov, r.mp))
        }
        val fronts = unique.filter { it.facing == CameraMetadata.LENS_FACING_FRONT }.sortedBy { it.id.toIntOrNull() ?: 999 }
        fronts.forEachIndexed { i, r -> out.add(Lens(r.id, "front", if (i == 0) "Frontal" else "Frontal ${i + 1}", true, r.fov, r.mp)) }
        unique.filter { it.facing == CameraMetadata.LENS_FACING_EXTERNAL }
            .forEachIndexed { i, r -> out.add(Lens(r.id, "external", if (i == 0) "Externa" else "Externa ${i + 1}", false, r.fov, r.mp)) }
        // nomes repetidos (duas "macro", por exemplo) ganham numero
        val seen = HashMap<String, Int>()
        return out.map { l ->
            val n = (seen[l.label] ?: 0) + 1
            seen[l.label] = n
            if (n > 1) l.copy(label = "${l.label} $n") else l
        }.sortedBy { listOf("main", "ultra", "tele", "macro", "back", "front", "external").indexOf(it.kind) }
    }

    /** Aceita id da camera ou o tipo ("ultra", "front"...), para presets valerem em qualquer aparelho. */
    fun resolve(all: List<Lens>, wanted: String): Lens? =
        all.firstOrNull { it.id == wanted } ?: all.firstOrNull { it.kind == wanted }
            ?: all.firstOrNull { it.kind == "main" } ?: all.firstOrNull()

    fun toJson(all: List<Lens>): JSONArray = JSONArray().also { a ->
        all.forEach { a.put(JSONObject().put("id", it.id).put("kind", it.kind).put("label", it.label)
            .put("front", it.front).put("fov", Math.round(it.fov)).put("mp", Math.round(it.megapixels * 10) / 10.0)) }
    }
}
