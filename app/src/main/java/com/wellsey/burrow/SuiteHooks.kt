package com.wellsey.burrow

import android.content.Context
import android.content.Intent
import android.os.Environment
import android.os.SystemClock
import com.wellsey.burrow.net.ServerStore
import com.wellsey.burrow.ui.screens.hasAllFilesAccess
import org.json.JSONObject

/** What this app adds to its link with Knock-Off. Suite.java checks who's asking. */
object SuiteHooks : SuiteBase() {
    /** Server passwords are locked with this phone's own key, so they travel separately. */
    override fun secrets(ctx: Context): JSONObject {
        val o = JSONObject()
        ServerStore(ctx).load().forEach { o.put(it.id, it.password) }
        return JSONObject().put("servers", o)
    }

    override fun restoreSecrets(ctx: Context, o: JSONObject) {
        val passwords = o.optJSONObject("servers") ?: return
        val store = ServerStore(ctx)
        store.save(store.load().map { it.copy(password = passwords.optString(it.id)) })
    }

    override fun searches() = true

    override fun search(ctx: Context, text: String): List<Suite.Hit> {
        if (!hasAllFilesAccess()) return emptyList()
        val until = SystemClock.elapsedRealtime() + 4000
        val root = Environment.getExternalStorageDirectory()
        val found = ArrayList<java.io.File>()
        for (f in root.walkTopDown().onEnter { (it == root || !it.name.startsWith(".")) && it.path != "${root.path}/Android" && it.canRead() }) {
            if (f != root && !f.name.startsWith(".") && f.name.contains(text, ignoreCase = true)) found += f
            if (found.size >= 200 || SystemClock.elapsedRealtime() > until) break
        }
        return found.sortedByDescending { it.lastModified() }.take(20).map { f ->
            Suite.Hit(f.name, f.parentFile?.path?.removePrefix(root.path)?.trim('/')?.ifEmpty { "Internal storage" }.orEmpty(), f.lastModified(),
                Suite.sign(ctx, Intent(ctx, MainActivity::class.java).putExtra(MainActivity.EXTRA_FILE, f.path)))
        }
    }
}
