package io.github.rojistack.arclipons.apps

import android.app.Activity
import android.app.AlertDialog
import android.content.ComponentName
import android.content.Intent
import android.graphics.drawable.Drawable
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.TextView

/** Dialog listing launchable apps. [onPick] gets (component as "pkg/.Activity", label). */
object AppPicker {
    private class Entry(val label: String, val component: String, val icon: Drawable)

    fun show(activity: Activity, onPick: (component: String, label: String) -> Unit) {
        val pm = activity.packageManager
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val entries = pm.queryIntentActivities(launcher, 0)
            .filter { it.activityInfo.packageName != activity.packageName }
            .map {
                Entry(
                    it.loadLabel(pm).toString(),
                    ComponentName(it.activityInfo.packageName, it.activityInfo.name).flattenToShortString(),
                    it.loadIcon(pm),
                )
            }
            .sortedBy { it.label.lowercase() }

        val density = activity.resources.displayMetrics.density
        val iconPx = (36 * density).toInt()
        val adapter = object : ArrayAdapter<Entry>(activity, android.R.layout.simple_list_item_1, entries) {
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                val tv = super.getView(position, convertView, parent) as TextView
                val e = getItem(position)!!
                tv.text = e.label
                e.icon.setBounds(0, 0, iconPx, iconPx)
                tv.setCompoundDrawables(e.icon, null, null, null)
                tv.compoundDrawablePadding = (16 * density).toInt()
                return tv
            }
        }
        AlertDialog.Builder(activity)
            .setTitle("Open an app in a window")
            .setAdapter(adapter) { _, i -> onPick(entries[i].component, entries[i].label) }
            .setNegativeButton("Cancel", null)
            .show()
    }
}
