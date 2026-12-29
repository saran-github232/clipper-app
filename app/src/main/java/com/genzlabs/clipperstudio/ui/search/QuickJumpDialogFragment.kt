package com.genzlabs.clipperstudio.ui.search

import android.app.Dialog
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.fragment.app.DialogFragment
import androidx.navigation.fragment.NavHostFragment
import com.genzlabs.clipperstudio.R
import com.google.android.material.dialog.MaterialAlertDialogBuilder

/**
 * Mobile equivalent of Ctrl+K Command Palette.
 */
class QuickJumpDialogFragment : DialogFragment() {
    private val commands = listOf(
        Triple("Projects Home", "/", R.id.homeFragment),
        Triple("Batch Clips (Trim / Merge / Auto Split)", "/batch", R.id.batchFragment),
        Triple("Script to Video Studio", "/script-to-video", R.id.scriptToVideoFragment),
        Triple("Voice Studio (1–50 Batch)", "/voice-studio", R.id.voiceStudioFragment),
        Triple("Motion & Frames Lab + Sub-Agents", "/motion-lab", R.id.motionLabFragment),
        Triple("Agents & G0–G5 QA Pipelines", "/agents", R.id.agentsFragment),
        Triple("Photo Studio", "/photo", R.id.photoStudioFragment),
        Triple("Settings & Integrations", "/settings", R.id.settingsFragment),
    )

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val ctx = requireContext()
        val root = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(32, 24, 32, 24)
            setBackgroundColor(ContextCompat.getColor(context, R.color.cs_bg_card))
        }
        val search = EditText(ctx).apply {
            hint = "Jump to studio or tool…"
            setTextColor(ContextCompat.getColor(context, R.color.cs_text_primary))
            setHintTextColor(ContextCompat.getColor(context, R.color.cs_text_muted))
        }
        val listBox = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        fun render(q: String) {
            val c = context ?: return
            listBox.removeAllViews()
            commands.filter { it.first.contains(q, true) || it.second.contains(q, true) }.forEach { (label, hint, destId) ->
                val row = TextView(c).apply {
                    text = "$label\n$hint"
                    textSize = 14f
                    setPadding(16, 20, 16, 20)
                    setTextColor(ContextCompat.getColor(c, R.color.cs_text_primary))
                    setOnClickListener {
                        if (isAdded) {
                            runCatching {
                                val navHost = activity?.supportFragmentManager?.findFragmentById(R.id.navHost) as? NavHostFragment
                                navHost?.navController?.navigate(destId)
                            }
                            dismissAllowingStateLoss()
                        }
                    }
                }
                listBox.addView(row, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            }
        }
        search.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = render(s?.toString().orEmpty())
            override fun afterTextChanged(s: Editable?) = Unit
        })
        root.addView(search)
        root.addView(listBox)
        render("")
        return MaterialAlertDialogBuilder(ctx)
            .setTitle("Quick Jump")
            .setView(root)
            .setNegativeButton("Close", null)
            .create()
    }
}
