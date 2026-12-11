package moe.matsuri.nb4a.ui

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.util.AttributeSet
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import androidx.preference.DropDownPreference
import androidx.preference.PreferenceViewHolder
import com.google.android.material.bottomsheet.BottomSheetDialog
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.ktx.getColorAttr

/**
 * Modern Material BottomSheet-backed dropdown preference replacing legacy Spinner popups.
 */
open class SimpleMenuPreference
@JvmOverloads constructor(
    context: Context?,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = androidx.preference.R.attr.dropdownPreferenceStyle,
    defStyleRes: Int = 0
) : DropDownPreference(context!!, attrs, defStyleAttr, defStyleRes) {

    override fun onBindViewHolder(holder: PreferenceViewHolder) {
        super.onBindViewHolder(holder)
        holder.itemView.findViewById<Spinner>(R.id.spinner)?.visibility = View.GONE
    }

    override fun onClick() {
        val entriesList = entries ?: return
        val valuesList = entryValues ?: return
        if (entriesList.isEmpty() || valuesList.isEmpty()) return

        val ctx = context
        val dp = ctx.resources.displayMetrics.density
        val primaryColor = ctx.getColorAttr(R.attr.colorPrimary)
        val textPrimary = ctx.getColorAttr(android.R.attr.textColorPrimary)
        val selectedBg = ColorUtils.setAlphaComponent(primaryColor, 26)
        val selectableBg = TypedValue().also {
            ctx.theme.resolveAttribute(android.R.attr.selectableItemBackground, it, true)
        }.resourceId

        val dialog = BottomSheetDialog(ctx)
        val root = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, (12 * dp).toInt(), 0, (16 * dp).toInt())
        }

        val handle = View(ctx).apply {
            layoutParams = LinearLayout.LayoutParams((36 * dp).toInt(), (4 * dp).toInt()).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                bottomMargin = (12 * dp).toInt()
            }
            setBackgroundColor(ColorUtils.setAlphaComponent(textPrimary, 60))
        }
        root.addView(handle)

        if (!title.isNullOrBlank()) {
            val titleView = TextView(ctx).apply {
                text = title
                textSize = 17f
                setTypeface(typeface, Typeface.BOLD)
                setTextColor(textPrimary)
                setPadding((20 * dp).toInt(), (4 * dp).toInt(), (20 * dp).toInt(), (12 * dp).toInt())
            }
            root.addView(titleView)
        }

        val listContainer = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
        }

        val currentIndex = findIndexOfValue(value)
        for (i in entriesList.indices) {
            val entryText = entriesList[i]?.toString().orEmpty()
            val entryVal = valuesList.getOrNull(i)?.toString() ?: continue
            val isSelected = i == currentIndex

            val row = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
                setPadding((20 * dp).toInt(), (14 * dp).toInt(), (20 * dp).toInt(), (14 * dp).toInt())
                if (isSelected) {
                    setBackgroundColor(selectedBg)
                } else {
                    setBackgroundResource(selectableBg)
                }
                setOnClickListener {
                    if (callChangeListener(entryVal)) {
                        value = entryVal
                    }
                    dialog.dismiss()
                }
            }

            val label = TextView(ctx).apply {
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                text = entryText
                textSize = 15f
                setTextColor(if (isSelected) primaryColor else textPrimary)
                if (isSelected) setTypeface(typeface, Typeface.BOLD)
            }
            row.addView(label)

            if (isSelected) {
                val check = ImageView(ctx).apply {
                    layoutParams = LinearLayout.LayoutParams((20 * dp).toInt(), (20 * dp).toInt())
                    setImageResource(R.drawable.ic_action_done)
                    imageTintList = ColorStateList.valueOf(primaryColor)
                }
                row.addView(check)
            }

            listContainer.addView(row)
        }

        val scroll = ScrollView(ctx).apply {
            addView(listContainer)
        }
        root.addView(scroll)

        dialog.setContentView(root)
        dialog.show()
    }
}
