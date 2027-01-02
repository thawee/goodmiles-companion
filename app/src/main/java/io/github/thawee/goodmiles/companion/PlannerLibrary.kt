package io.github.thawee.goodmiles.companion

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.room.*
import java.io.File
import java.util.UUID
import kotlinx.coroutines.*

@Entity
internal data class PlannerTrip(
    @PrimaryKey val id: String,
    val json: String,
    val state: String = "Active",
    val start: String = "",
    val end: String = "",
    val budget: Double = 0.0,
    val supplies: String = "{}",
    val dirty: Boolean = false,
    val baseline: String? = null,
    val synced: Long = 0,
) {
    fun plan() = TripPlanCodec.decode(json)
    fun edit(plan: TripPlanModel) = copy(json = TripPlanCodec.encode(plan.copy(tripId = id)), dirty = true)

    fun acknowledge(sent: PlannerTrip, accepted: TripPlanModel, nowMs: Long): PlannerTrip? {
        if (id != sent.id || accepted.tripId != id || baseline != sent.baseline || synced != sent.synced) return null
        val merged = reconcile(sent.plan(), plan(), accepted) ?: return null
        return copy(json = TripPlanCodec.encode(merged), dirty = merged.content() != accepted.content(),
            baseline = TripPlanCodec.encode(accepted), synced = nowMs)
    }
}

@Dao
internal interface PlannerDao {
    @Query("SELECT * FROM PlannerTrip ORDER BY rowid DESC")
    fun load(): List<PlannerTrip>

    @Upsert
    fun save(rows: List<PlannerTrip>)
}

@Database(entities = [PlannerTrip::class], version = 1, exportSchema = false)
internal abstract class PlannerDb : RoomDatabase() {
    abstract fun trips(): PlannerDao
    companion object {
        private val instances = mutableMapOf<String, PlannerDb>()
        @Synchronized fun open(context: Context): PlannerDb {
            val name = if (PhoneBackupStore(context).directory == context.filesDir) "planner.db" else "restored-planner.db"
            return instances.getOrPut(name) {
                Room.databaseBuilder(context.applicationContext, PlannerDb::class.java, name).build()
            }
        }
    }
}

internal fun exportLibrary(rows: List<PlannerTrip>) = SimpleJson.encode(mapOf("trips" to rows.map {
    mapOf("plan" to it.json, "state" to it.state, "start" to it.start, "end" to it.end,
        "budget" to it.budget, "supplies" to it.supplies)
}))

internal fun importLibrary(text: String): List<PlannerTrip> {
    val rows = SimpleJson.parseObject(text).arr("trips").map { value ->
        val row = SimpleJson.parseObject(SimpleJson.encode(value))
        val json = requireNotNull(row.str("plan"))
        val plan = TripPlanCodec.decode(json)
        require(plan.tripId.isNotBlank() && (SimpleJson.parseObject(json)["stops"] as? List<*>)?.size == plan.stops.size)
        require(plan.stops.distinctBy { it.id }.size == plan.stops.size)
        val state = requireNotNull(row.str("state"))
        require(state in listOf("Draft", "Upcoming", "Active", "Completed"))
        PlannerTrip(plan.tripId, json, state, row.str("start").orEmpty(), row.str("end").orEmpty(),
            row.doubleVal("budget") ?: 0.0, row.str("supplies")?.also { SimpleJson.parseObject(it) } ?: "{}", dirty = true)
    }
    require(rows.count { it.state == "Active" } == 1 && rows.distinctBy { it.id }.size == rows.size)
    return rows
}

internal fun newTrip(title: String, state: String = "Draft"): PlannerTrip {
    val id = UUID.randomUUID().toString()
    val plan = TripPlanModel(title, tripId = id, packing = PackingChecklistModel().items)
    return PlannerTrip(id, TripPlanCodec.encode(plan), state)
}

internal data class PlanReview(val trip: PlannerTrip, val remote: CabinPlan, val target: String)

internal class PlannerLibrary private constructor(private val context: Context) {
    companion object {
        private val libraries = mutableMapOf<File, PlannerLibrary>()
        @Synchronized fun get(context: Context) = libraries.getOrPut(PhoneBackupStore(context).directory) {
            PlannerLibrary(context.applicationContext)
        }
    }

    private val backup = PhoneBackupStore(context)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val writer = Dispatchers.IO.limitedParallelism(1)
    private val dao get() = PlannerDb.open(context).trips()
    var rows by mutableStateOf(emptyList<PlannerTrip>())
        private set
    val active get() = rows.first { it.state == "Active" }
    var selected by mutableStateOf("")
    val current get() = rows.firstOrNull { it.id == selected } ?: active
    var saved by mutableStateOf(false)
        private set
    var problem by mutableStateOf(false)
        private set
    var message by mutableStateOf("Saved on phone")
        private set
    var review by mutableStateOf<PlanReview?>(null)
        private set
    var busy by mutableStateOf(false)
        private set
    var trusted by mutableStateOf(false)
        private set
    private var target = ""
    private var legacy = false
    private var loading = false

    fun load(store: CompanionStore) {
        if (loading || rows.isNotEmpty()) return
        loading = true
        problem = false
        scope.launch {
            try {
                rows = withContext(writer) {
                    val existing = dao.load()
                    val file = File(backup.directory, "planner-library.json")
                    when {
                        existing.isNotEmpty() -> existing
                        file.exists() -> importLibrary(file.readText()).also { dao.save(it) }
                        else -> {
                            val old = store.loadTripPlan()
                            val list = store.loadPackingChecklist()
                            val plan = old.copy(tripId = old.tripId.ifBlank { UUID.randomUUID().toString() },
                                packing = list.items, packed = list.items.filter { it in list.packed })
                            listOf(PlannerTrip(plan.tripId, TripPlanCodec.encode(plan), dirty = store.tripPlanDirty))
                                .also { if (old != TripPlanModel() || store.tripPlanDirty) dao.save(it) }
                        }
                    }.also { require(it.count { row -> row.state == "Active" } == 1); it.forEach { row -> row.plan() } }
                }
                saved = true
            } catch (_: Exception) { problem = true }
            finally { loading = false }
        }
    }

    private var writeId = 0L

    private fun save(next: List<PlannerTrip>) {
        val sequence = ++writeId
        if (rows.isNotEmpty() && next.first { it.state == "Active" } != active) review = null
        rows = next
        saved = false
        problem = false
        scope.launch {
            val ok = runCatching {
                withContext(writer) {
                    check(backup.phone.edit().putBoolean("planner_saved", true).commit())
                    dao.save(next)
                }
            }.isSuccess
            if (sequence == writeId) { saved = ok; problem = !ok }
        }
    }

    fun retry() = save(rows.toList())
    fun update(row: PlannerTrip) = save(rows.map { if (it.id == row.id) row else it })
    fun edit(plan: TripPlanModel) {
        if (plan.tripId == current.id) update(current.edit(plan))
    }
    fun add(row: PlannerTrip) {
        selected = row.id
        save(rows + row)
    }
    fun activate(row: PlannerTrip, finish: Boolean = false) {
        selected = row.id
        save(rows.map {
            when (it.id) {
                row.id -> it.copy(state = "Active", dirty = true, baseline = null, synced = 0)
                active.id -> it.copy(state = if (finish) "Completed" else "Draft")
                else -> it
            }
        })
    }
    fun pair(url: String) {
        if (target == url) return
        target = url
        trusted = url.isNotBlank() && backup.phone.getString("planner_peer", "") == url
        review = null
        legacy = false
        message = "Saved on phone"
    }
    fun setTrust(url: String, allow: Boolean) {
        if (url != target || pairedTripUrl(url) == null || busy) return
        backup.phone.edit().putString("planner_peer", if (allow) url else "").apply()
        trusted = allow
        review = null
        message = if (allow) "Ready to sync" else "Sync paused"
        if (allow) sync(url, manual = true)
    }

    fun sync(url: String, manual: Boolean = false, choice: PlanReview? = null, keepPhone: Boolean = false) {
        if (!trusted || url != target || busy || !saved || (legacy && !manual) || (review != null && !manual)) return
        if (pairedTripUrl(url) == null) { message = "Pair with a Cabin link to sync"; return }
        val row = active
        val local = row.plan()
        if (choice != null && (choice != review || choice.trip != row || choice.target != url)) return
        if (!manual && !row.dirty && row.baseline == null && local.stops.isEmpty()) return
        busy = true
        scope.launch {
            try {
                val remote = withContext(Dispatchers.IO) { exchangeTrip(url) }
                if (url != target || row != active) return@launch
                legacy = !remote.supportsRevision
                val other = remote.plan
                if (legacy && !manual) { message = "Older Cabin · manual sync only"; return@launch }
                val resolved = choice != null && choice.remote == remote
                val merged = when {
                    resolved && keepPhone -> local
                    resolved -> other
                    legacy -> null
                    else -> reconcile(row.baseline?.let(TripPlanCodec::decode), local, other)
                }
                if (merged == null || choice != null && !resolved) {
                    review = PlanReview(row, remote, url)
                    message = "Review both trips before syncing"
                    return@launch
                }
                val pushing = merged.content() != other.content()
                val result = if (pushing) withContext(Dispatchers.IO) {
                    exchangeTrip(url, merged.copy(revision = other.revision), other.revision.takeUnless { legacy }).plan
                } else other
                if (url != target) return@launch
                if (row != active) {
                    // Retain newer phone edits and the acknowledged baseline for the next retry.
                    if (!legacy && pushing) active.acknowledge(row, result, System.currentTimeMillis())?.let(::update)
                    return@launch
                }
                if (legacy && pushing) {
                    require(result.title == local.title && result.stops.map { it.name } == local.stops.map { it.name })
                }
                val accepted = when {
                    legacy && pushing -> local
                    result.tripId.isBlank() -> result.copy(tripId = row.id, packing = local.packing, packed = local.packed)
                    else -> result
                }
                val json = TripPlanCodec.encode(accepted)
                val baseline = if (legacy) null else TripPlanCodec.encode(result)
                if (row.json != json || row.dirty || row.baseline != baseline || resolved) {
                    var next = rows
                    val different = accepted.tripId != row.id
                    if (resolved && !keepPhone && !different && local.content() != other.content()) {
                        val copy = newTrip(local.title)
                        next = next + row.copy(id = copy.id, state = "Draft", baseline = null, synced = 0)
                            .edit(local.copy(title = local.title + " · phone copy"))
                    }
                    if (different) {
                        val previous = next.find { it.id == accepted.tripId }
                        if (previous != null && previous.plan().content() != accepted.content()) {
                            val copy = newTrip(previous.plan().title)
                            next = next + previous.copy(id = copy.id, state = "Draft", baseline = null, synced = 0)
                                .edit(previous.plan().copy(title = previous.plan().title + " · phone copy"))
                        }
                        next = next.map { if (it.id == row.id) it.copy(state = "Draft") else it }
                        if (current.id == row.id) selected = accepted.tripId
                    }
                    val source = next.find { it.id == accepted.tripId } ?: PlannerTrip(accepted.tripId, json)
                    val updated = source.copy(state = "Active", json = json, dirty = false, baseline = baseline, synced = System.currentTimeMillis())
                    save(next.filterNot { it.id == updated.id } + updated)
                }
                review = null
                message = if (legacy) "Manual sync · older Cabin" else "Synced with Cabin · revision ${result.revision}"
            } catch (_: Exception) {
                message = if (legacy) "Manual sync failed · try again" else "Sync incomplete · will retry"
            } finally { busy = false }
        }
    }
}
