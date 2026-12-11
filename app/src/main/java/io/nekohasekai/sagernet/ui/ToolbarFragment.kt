package io.nekohasekai.sagernet.ui

import android.os.Build
import android.os.Bundle
import android.view.KeyEvent
import android.view.View
import androidx.appcompat.widget.Toolbar
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import androidx.fragment.app.Fragment
import io.nekohasekai.sagernet.R

open class ToolbarFragment : Fragment {

    constructor() : super()
    constructor(contentLayoutId: Int) : super(contentLayoutId)

    lateinit var toolbar: Toolbar
    open val showBackButton: Boolean = false

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        if (Build.VERSION.SDK_INT >= 35) {
            view.findViewById<View>(R.id.appbar)?.let { appBar ->
                ViewCompat.setOnApplyWindowInsetsListener(appBar) { v, insets ->
                    val top = insets.getInsets(WindowInsetsCompat.Type.statusBars()).top
                    v.updatePadding(top = top)
                    insets
                }
                ViewCompat.requestApplyInsets(appBar)
            }
        }
        val tb = view.findViewById<Toolbar>(R.id.toolbar) ?: return
        toolbar = tb
        if (showBackButton) {
            toolbar.setNavigationIcon(R.drawable.baseline_arrow_back_24)
            toolbar.setNavigationOnClickListener {
                (activity as? MainActivity)?.navigateBackFromSubPage()
            }
        } else {
            toolbar.navigationIcon = null
            toolbar.setNavigationOnClickListener(null)
        }
    }

    open fun onKeyDown(ketCode: Int, event: KeyEvent) = false
    open fun onBackPressed(): Boolean = false
}
