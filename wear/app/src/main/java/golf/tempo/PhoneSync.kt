package golf.tempo

import android.content.Context
import android.net.Uri
import com.google.android.gms.wearable.PutDataMapRequest
import com.google.android.gms.wearable.Wearable

/**
 * Sends swings to the phone app through the Wear OS data layer. Data items are kept by Google Play
 * services and delivered whenever watch and phone are connected, so nothing is lost while apart.
 * Both apps share the application id and signing key, which the data layer requires.
 */
object PhoneSync {
    fun pushSwings(ctx: Context, encoded: String, min: Double, max: Double) = put(ctx) {
        PutDataMapRequest.create("/swings").apply {
            dataMap.putString("swings", encoded)
            dataMap.putDouble("min", min); dataMap.putDouble("max", max)
            dataMap.putLong("updated", System.currentTimeMillis())
        }
    }

    fun pushRaw(ctx: Context, ts: Long, csv: String, rejectedReason: String?) = put(ctx) {
        PutDataMapRequest.create("/raw/$ts").apply {
            dataMap.putString("csv", csv)
            dataMap.putLong("ts", ts)
            rejectedReason?.let { dataMap.putString("rejected", it) }
        }
    }

    fun deleteRaw(ctx: Context, ts: Long) {
        try { Wearable.getDataClient(ctx).deleteDataItems(Uri.Builder().scheme("wear").path("/raw/$ts").build()) } catch (_: Exception) {}
    }

    private fun put(ctx: Context, build: () -> PutDataMapRequest) {
        try { Wearable.getDataClient(ctx).putDataItem(build().asPutDataRequest().setUrgent()) } catch (_: Exception) {}
    }
}
