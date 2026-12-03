package io.github.chornge.kmpeer

import android.util.Log
import com.google.android.gms.tasks.Tasks
import com.google.android.gms.wearable.DataEvent
import com.google.android.gms.wearable.DataEventBuffer
import com.google.android.gms.wearable.DataMapItem
import com.google.android.gms.wearable.Wearable
import com.google.android.gms.wearable.WearableListenerService
import java.util.concurrent.TimeUnit

internal object Receiving {
    @Volatile
    var receiver: PeerReceiver? = null
}

internal actual fun startReceiving(receiver: PeerReceiver) {
    Receiving.receiver = receiver
}

/** Declared in kmpeer's own manifest, which merges into the app's. */
internal class KmpeerListenerService : WearableListenerService() {

    override fun onDataChanged(events: DataEventBuffer) {
        // The Data Layer reports every publish back to the device that made it; Apple never does.
        val localNodeId = runCatching {
            Tasks.await(Wearable.getNodeClient(this).localNode, NODE_WAIT_SECONDS, TimeUnit.SECONDS).id
        }.getOrNull()
        events.use { buffer ->
            buffer.forEach { event ->
                if (event.type != DataEvent.TYPE_CHANGED) return@forEach
                if (localNodeId != null && event.dataItem.uri.host == localNodeId) return@forEach
                val path = event.dataItem.uri.path ?: return@forEach
                val receiver = Receiving.receiver
                if (receiver == null) {
                    Log.w(TAG, "a payload arrived before Kmpeer.start; call it in Application.onCreate")
                    return@forEach
                }
                receiver(path, DataMapItem.fromDataItem(event.dataItem).dataMap.toPayload())
            }
        }
    }

    private companion object {
        const val TAG = "kmpeer"
        const val NODE_WAIT_SECONDS = 10L
    }
}
