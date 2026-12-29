package io.github.lantercx.gpssimulator.ipc

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Binder
import android.os.Process
import io.github.lantercx.gpssimulator.data.SnapshotStore
import io.github.lantercx.gpssimulator.model.TargetUidFilter

/**
 * Read-only control-plane IPC endpoint.
 * Strictly authorizes only SYSTEM_UID (1000), PHONE_UID (1001), and own UID.
 * All other callers receive SecurityException.
 */
class SimulationStateProvider : ContentProvider() {
    override fun onCreate(): Boolean = true

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?
    ): Cursor {
        val callingUid = Binder.getCallingUid()
        if (!TargetUidFilter.isAuthorizedIpcCaller(callingUid, Process.myUid())) {
            throw SecurityException("Unauthorized UID $callingUid for SimulationStateProvider")
        }

        when (callingUid) {
            TargetUidFilter.SYSTEM_UID -> SnapshotStore.recordSystemServerPoll()
            TargetUidFilter.PHONE_UID -> SnapshotStore.recordPhoneProcessPoll()
        }

        val json = SnapshotStore.currentSnapshot().toJson()
        val cursor = MatrixCursor(arrayOf(COLUMN_SNAPSHOT_JSON))
        cursor.addRow(arrayOf(json))
        return cursor
    }

    override fun getType(uri: Uri): String = "application/json"

    override fun insert(uri: Uri, values: ContentValues?): Uri? {
        throw UnsupportedOperationException("Read-only provider")
    }

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int {
        throw UnsupportedOperationException("Read-only provider")
    }

    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<out String>?
    ): Int {
        throw UnsupportedOperationException("Read-only provider")
    }

    companion object {
        const val AUTHORITY = "io.github.lantercx.gpssimulator.state"
        const val COLUMN_SNAPSHOT_JSON = "snapshot_json"
        val CONTENT_URI: Uri = Uri.parse("content://$AUTHORITY/snapshot")
    }
}
