package moe.matsuri.nb4a.ui

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.annotation.DrawableRes
import androidx.core.graphics.ColorUtils
import com.google.android.material.bottomsheet.BottomSheetDialog
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.ktx.getColorAttr

/**
 * Reusable modern Material BottomSheet menu builder for action & option pickers.
 */
class ModernSheetMenu(private val context: Context, private val title: CharSequence? = null) {

    sealed class Entry {
        data class Header(val title: CharSequence, @DrawableRes val iconRes: Int = 0) : Entry()
        data class Action(
            val label: CharSequence,
            @DrawableRes val iconRes: Int = 0,
            val checked: Boolean = false,
            val destructive: Boolean = false,
            val onClick: () -> Unit
        ) : Entry()
    }

    private val entries = mutableListOf<Entry>()

    fun addHeader(title: CharSequence, @DrawableRes iconRes: Int = 0): ModernSheetMenu {
        entries.add(Entry.Header(title, iconRes))
        return this
    }

    fun addAction(
        label: CharSequence,
        @DrawableRes iconRes: Int = 0,
        checked: Boolean = false,
        destructive: Boolean = false,
        onClick: () -> Unit
    ): ModernSheetMenu {
        entries.add(Entry.Action(label, iconRes, checked, destructive, onClick))
        return this
    }

    fun show(): BottomSheetDialog {
        val dp = context.resources.displayMetrics.density
        val primaryColor = context.getColorAttr(R.attr.colorPrimary)
        val textPrimary = context.getColorAttr(android.R.attr.textColorPrimary)
        val textSecondary = context.getColorAttr(android.R.attr.textColorSecondary)
        val selectedBg = ColorUtils.setAlphaComponent(primaryColor, 26)
        val selectableBg = TypedValue().also {
            context.theme.resolveAttribute(android.R.attr.selectableItemBackground, it, true)
        }.resourceId

        val dialog = BottomSheetDialog(context)
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, (12 * dp).toInt(), 0, (16 * dp).toInt())
        }

        val handle = View(context).apply {
            layoutParams = LinearLayout.LayoutParams((36 * dp).toInt(), (4 * dp).toInt()).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                bottomMargin = (12 * dp).toInt()
            }
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 2f * dp
                setColor(ColorUtils.setAlphaComponent(textPrimary, 60))
            }
        }
        root.addView(handle)

        if (!title.isNullOrBlank()) {
            val titleView = TextView(context).apply {
                text = title
                textSize = 17f
                setTypeface(typeface, Typeface.BOLD)
                setTextColor(textPrimary)
                setPadding((20 * dp).toInt(), (4 * dp).toInt(), (20 * dp).toInt(), (10 * dp).toInt())
            }
            root.addView(titleView)
        }

        val listContainer = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
        }

        var prevWasAction = false
        for (entry in entries) {
            when (entry) {
                is Entry.Header -> {
                    if (prevWasAction) {
                        val divider = View(context).apply {
                            layoutParams = LinearLayout.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                (1 * dp).toInt().coerceAtLeast(1)
                            ).apply {
                                topMargin = (6 * dp).toInt()
                                bottomMargin = (4 * dp).toInt()
                            }
                            setBackgroundColor(ColorUtils.setAlphaComponent(textPrimary, 24))
                        }
                        listContainer.addView(divider)
                    }
                    if (entry.iconRes != 0) {
                        val headerRow = LinearLayout(context).apply {
                            orientation = LinearLayout.HORIZONTAL
                            gravity = Gravity.CENTER_VERTICAL
                            setPadding((20 * dp).toInt(), (10 * dp).toInt(), (20 * dp).toInt(), (6 * dp).toInt())
                        }
                        val headerIcon = ImageView(context).apply {
                            layoutParams = LinearLayout.LayoutParams(
                                (18 * dp).toInt(),
                                (18 * dp).toInt()
                            ).apply {
                                marginEnd = (10 * dp).toInt()
                            }
                            setImageResource(entry.iconRes)
                            imageTintList = ColorStateList.valueOf(primaryColor)
                        }
                        val headerView = TextView(context).apply {
                            text = entry.title
                            textSize = 14f
                            setTypeface(typeface, Typeface.BOLD)
                            setTextColor(primaryColor)
                        }
                        headerRow.addView(headerIcon)
                        headerRow.addView(headerView)
                        listContainer.addView(headerRow)
                    } else {
                        val headerView = TextView(context).apply {
                            text = entry.title
                            textSize = 14f
                            setTypeface(typeface, Typeface.BOLD)
                            setTextColor(primaryColor)
                            setPadding((20 * dp).toInt(), (10 * dp).toInt(), (20 * dp).toInt(), (6 * dp).toInt())
                        }
                        listContainer.addView(headerView)
                    }
                    prevWasAction = false
                }

                is Entry.Action -> {
                    prevWasAction = true
                    val row = LinearLayout(context).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        layoutParams = LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT
                        )
                        setPadding(
                            (20 * dp).toInt(),
                            (13 * dp).toInt(),
                            (20 * dp).toInt(),
                            (13 * dp).toInt()
                        )
                        if (entry.checked) {
                            setBackgroundColor(selectedBg)
                        } else {
                            setBackgroundResource(selectableBg)
                        }
                        setOnClickListener {
                            dialog.dismiss()
                            entry.onClick()
                        }
                    }

                    if (entry.iconRes != 0) {
                        val icon = ImageView(context).apply {
                            layoutParams = LinearLayout.LayoutParams(
                                (22 * dp).toInt(),
                                (22 * dp).toInt()
                            ).apply {
                                marginEnd = (16 * dp).toInt()
                            }
                            setImageResource(entry.iconRes)
                            imageTintList = ColorStateList.valueOf(
                                if (entry.checked) primaryColor else textSecondary
                            )
                        }
                        row.addView(icon)
                    }

                    val label = TextView(context).apply {
                        layoutParams = LinearLayout.LayoutParams(
                            0,
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                            1f
                        )
                        text = entry.label
                        textSize = 15f
                        setTextColor(if (entry.checked) primaryColor else textPrimary)
                        if (entry.checked) setTypeface(typeface, Typeface.BOLD)
                    }
                    row.addView(label)

                    if (entry.checked) {
                        val check = ImageView(context).apply {
                            layoutParams = LinearLayout.LayoutParams(
                                (20 * dp).toInt(),
                                (20 * dp).toInt()
                            )
                            setImageResource(R.drawable.ic_action_done)
                            imageTintList = ColorStateList.valueOf(primaryColor)
                        }
                        row.addView(check)
                    }

                    listContainer.addView(row)
                }
            }
        }

        val scroll = ScrollView(context).apply {
            addView(listContainer)
        }
        root.addView(scroll)

        dialog.setContentView(root)
        dialog.show()
        return dialog
    }
}
