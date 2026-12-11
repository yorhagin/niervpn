package io.nekohasekai.sagernet.ui

import android.annotation.SuppressLint
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.text.SpannableStringBuilder
import android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
import android.text.style.ForegroundColorSpan
import android.view.MenuItem
import android.view.View
import androidx.appcompat.widget.Toolbar
import androidx.core.view.ViewCompat
import androidx.core.view.doOnLayout
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.databinding.LayoutLogcatBinding
import io.nekohasekai.sagernet.ktx.*
import io.nekohasekai.sagernet.widget.ListListener
import libcore.Libcore
import moe.matsuri.nb4a.utils.SendLog

class LogcatFragment : ToolbarFragment(R.layout.layout_logcat),
    Toolbar.OnMenuItemClickListener {

    override val showBackButton: Boolean = true

    lateinit var binding: LayoutLogcatBinding

    @SuppressLint("RestrictedApi", "WrongConstant")
    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        toolbar.setTitle(R.string.menu_log)

        toolbar.inflateMenu(R.menu.logcat_menu)
        toolbar.setOnMenuItemClickListener(this)

        binding = LayoutLogcatBinding.bind(view)

        binding.termDotRed.background = circleDot(0xFFE06C75.toInt())
        binding.termDotYellow.background = circleDot(0xFFE5C07B.toInt())
        binding.termDotGreen.background = circleDot(0xFF98C379.toInt())

        if (Build.VERSION.SDK_INT >= 23) {
            binding.textview.breakStrategy = 0 // simple
        }

        ViewCompat.setOnApplyWindowInsetsListener(binding.root, ListListener)

        reloadSession()
    }

    private fun circleDot(color: Int) = GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        setColor(color)
    }

    private fun colorForLine(line: String): Int {
        return when {
            line.startsWith("$ ") -> 0xFF61AFEF.toInt()
            line.contains("ERROR[") || line.contains("FATAL[") || line.contains(" [Error]") -> 0xFFE06C75.toInt()
            line.contains("WARN[") || line.contains(" [Warning]") -> 0xFFE5C07B.toInt()
            line.contains("INFO[") || line.contains(" [Info]") -> 0xFF98C379.toInt()
            line.contains("DEBUG[") || line.contains("TRACE[") -> 0xFF56B6C2.toInt()
            else -> 0xFFD0D7DE.toInt()
        }
    }

    private fun reloadSession() {
        val raw = String(SendLog.getNekoLog(50 * 1024))
        val promptLine = "$ journalctl -u niervpn --no-pager\n"
        val combined = if (raw.isBlank()) "$promptLine(no log output yet)\n" else "$promptLine$raw"
        val span = SpannableStringBuilder(combined)
        var offset = 0
        var lineCount = 0
        for (line in combined.lines()) {
            val end = offset + line.length
            span.setSpan(
                ForegroundColorSpan(colorForLine(line)),
                offset,
                end,
                SPAN_EXCLUSIVE_EXCLUSIVE
            )
            offset = end + 1
            if (line.isNotBlank() && !line.startsWith("$ ")) {
                lineCount++
            }
        }
        binding.textview.text = span
        binding.logLineCount.text = "$lineCount lines"
        binding.logFooterInfo.text = if (raw.isNotEmpty()) "${raw.length / 1024} KB" else "empty"
        binding.textview.clearFocus()
        binding.textview.doOnLayout {
            binding.scroolview.scrollTo(0, binding.textview.height)
        }
    }

    override fun onMenuItemClick(item: MenuItem): Boolean {
        when (item.itemId) {
            R.id.action_clear_logcat -> {
                runOnDefaultDispatcher {
                    try {
                        Libcore.nekoLogClear()
                        Runtime.getRuntime().exec("/system/bin/logcat -c")
                    } catch (e: Exception) {
                        onMainDispatcher {
                            snackbar(e.readableMessage).show()
                        }
                        return@runOnDefaultDispatcher
                    }
                    onMainDispatcher {
                        binding.textview.text = "$ clear\n"
                        binding.logLineCount.text = "0 lines"
                        binding.logFooterInfo.text = "empty"
                    }
                }
            }

            R.id.action_send_logcat -> {
                val context = requireContext()
                runOnDefaultDispatcher {
                    SendLog.sendLog(context, "NB4A")
                }
            }

            R.id.action_refresh -> {
                reloadSession()
            }
        }
        return true
    }
}
