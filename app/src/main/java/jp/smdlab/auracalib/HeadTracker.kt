package jp.smdlab.auracalib

import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import androidx.xr.arcore.ArDevice
import androidx.xr.arcore.RenderViewpoint
import androidx.xr.arcore.TrackingState
import androidx.xr.runtime.DeviceTrackingMode
import androidx.xr.runtime.Session
import androidx.xr.runtime.SessionConfigureSuccess
import androidx.xr.runtime.SessionCreateSuccess
import androidx.xr.runtime.math.Pose
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.atomic.AtomicReference

/**
 * Where the glasses are, from their own tracking (ARCore for Jetpack XR): the head's pose in the
 * world, read on the camera thread, and where the display draws each eye's view from it.
 *
 * The head's axes are Jetpack XR's (OpenXR's): x right, y up, z back, metres.
 */
class HeadTracker(private val activity: ComponentActivity, private val log: (String) -> Unit) {

    /** A head pose and when it came (elapsedRealtimeNanos). */
    private class Seen(val pose: Rigid, val nanos: Long)

    /** The latest head pose, while it is tracked. */
    private val head = AtomicReference<Seen?>(null)
    /** Tracking, once configured (read on the camera thread). */
    @Volatile private var session: Session? = null
    /** Created, kept to configure again (on the main thread only). */
    private var created: Session? = null
    private var starting = false

    /** The head's pose now (head to world), or null when it is not tracked, is too old, or tracking did not start. */
    fun headToWorld(): Rigid? {
        val seen = head.get() ?: return null
        return seen.pose.takeIf { SystemClock.elapsedRealtimeNanos() - seen.nanos < MAX_AGE_NANOS }
    }

    /** The activity paused: tracking stops, so no pose from before may be taken as now. */
    fun pause() = head.set(null)

    /** On the main thread. Again after a failure (say, once the permission is given). */
    fun start() {
        if (session != null || starting) return
        starting = true
        activity.lifecycleScope.launch {
            try {
                begin()
            } finally {
                starting = false
            }
        }
    }

    private suspend fun begin() {
        val s = created ?: run {
            val result = runCatching { Session.create(context = activity, lifecycleOwner = activity) }
                .getOrElse { e -> log("頭の追跡を始められない: $e"); return }
            if (result !is SessionCreateSuccess) {
                log("頭の追跡を始められない: $result")
                return
            }
            result.session.also { created = it }
        }
        val configured = runCatching { s.configure(s.config.copy(deviceTracking = DeviceTrackingMode.LAST_KNOWN)) }
            .getOrElse { e -> log("頭の追跡を設定できない: $e"); return }
        if (configured !is SessionConfigureSuccess) {
            log("頭の追跡を設定できない（権限 android.permission.HEAD_TRACKING は？）: $configured")
            return
        }
        session = s
        starting = false
        log("頭の追跡を開始")
        ArDevice.getInstance(s).state.collect { state ->
            head.set(if (state.trackingState == TrackingState.TRACKING) Seen(state.devicePose.toRigid(), SystemClock.elapsedRealtimeNanos()) else null)
        }
    }

    /**
     * Where the display draws each eye's view from, relative to the head, and its field of view
     * (left, right, up, down in degrees), for the record; null when not known.
     */
    fun eyes(): JSONObject? {
        val s = session ?: return null
        return runCatching {
            JSONObject().apply {
                for ((name, viewpoint) in listOf("left" to RenderViewpoint.left(s), "right" to RenderViewpoint.right(s))) {
                    val state = viewpoint.state.value
                    val p = state.localPose
                    val fov = state.fieldOfView
                    val angles = listOf(fov.angleLeft, fov.angleRight, fov.angleUp, fov.angleDown)
                    val numbers = angles + listOf(p.translation.x, p.translation.y, p.translation.z, p.rotation.w)
                    // Before the display has drawn, the views are empty: nothing to record
                    if (angles.all { it == 0f } || numbers.any { !it.isFinite() }) return null
                    put(name, JSONObject().apply {
                        put("position", JSONArray(listOf(p.translation.x, p.translation.y, p.translation.z).map { it.toDouble() }))
                        put("rotationXyzw", JSONArray(listOf(p.rotation.x, p.rotation.y, p.rotation.z, p.rotation.w).map { it.toDouble() }))
                        put("fovDeg", JSONArray(listOf(fov.angleLeft, fov.angleRight, fov.angleUp, fov.angleDown).map { Math.toDegrees(it.toDouble()) }))
                    })
                }
            }
        }.onFailure { log("目の位置を読めない: $it") }.getOrNull()
    }

    private companion object {
        /** A pose older than this is not taken as the head's now (the tracking runs at the display's rate). */
        const val MAX_AGE_NANOS = 500_000_000L
    }

    private fun Pose.toRigid() = Rigid.fromQuaternion(
        rotation.x.toDouble(), rotation.y.toDouble(), rotation.z.toDouble(), rotation.w.toDouble(),
        doubleArrayOf(translation.x.toDouble(), translation.y.toDouble(), translation.z.toDouble()),
    )
}
