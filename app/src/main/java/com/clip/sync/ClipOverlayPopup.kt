package com.clip.sync

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.TextUtils
import android.util.TypedValue
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.google.android.material.color.DynamicColors
import com.google.android.material.color.MaterialColors

object ClipOverlayPopup {
    private val mainHandler = Handler(Looper.getMainLooper())
    private var currentView: View? = null
    private var dismissRunnable: Runnable? = null

    fun show(context: Context, env: ClipEnvelope, fromRole: String) {
        if (!Settings.canDrawOverlays(context)) return
        mainHandler.post {
            dismiss(context)
            try {
                val baseCtx = ContextThemeWrapper(context, R.style.Theme_ClipSYNC)
                val themedCtx = DynamicColors.wrapContextIfAvailable(baseCtx)
                val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
                val density = context.resources.displayMetrics.density
                fun dp(v: Int) = (v * density).toInt()

                val bgSurface = MaterialColors.getColor(
                    themedCtx,
                    com.google.android.material.R.attr.colorSurfaceContainerHigh,
                    Color.parseColor("#1E1E24")
                )
                val strokeColor = MaterialColors.getColor(
                    themedCtx,
                    com.google.android.material.R.attr.colorOutlineVariant,
                    Color.parseColor("#44FFFFFF")
                )
                val accentColor = MaterialColors.getColor(
                    themedCtx,
                    com.google.android.material.R.attr.colorPrimary,
                    Color.parseColor("#A8C7FA")
                )
                val onPrimary = MaterialColors.getColor(
                    themedCtx,
                    com.google.android.material.R.attr.colorOnPrimary,
                    Color.parseColor("#062E6F")
                )
                val tonalBg = MaterialColors.getColor(
                    themedCtx,
                    com.google.android.material.R.attr.colorSecondaryContainer,
                    Color.parseColor("#334155")
                )
                val onTonal = MaterialColors.getColor(
                    themedCtx,
                    com.google.android.material.R.attr.colorOnSecondaryContainer,
                    Color.WHITE
                )
                val onSurface = MaterialColors.getColor(
                    themedCtx,
                    com.google.android.material.R.attr.colorOnSurface,
                    Color.WHITE
                )
                val onSurfaceVariant = MaterialColors.getColor(
                    themedCtx,
                    com.google.android.material.R.attr.colorOnSurfaceVariant,
                    Color.LTGRAY
                )

                val root = LinearLayout(themedCtx).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(18), dp(14), dp(18), dp(12))
                    background = GradientDrawable().apply {
                        setColor(bgSurface)
                        cornerRadius = dp(22).toFloat()
                        setStroke(dp(1), strokeColor)
                    }
                    elevation = dp(10).toFloat()
                    alpha = 0f
                    translationY = -dp(24).toFloat()
                }

                val isImage = env.type == ClipEnvelope.TYPE_IMAGE
                val isHandoff = env.type == ClipEnvelope.TYPE_HANDOFF
                val smart = if (!isImage) ClipSmartParser.analyze(env.body) else SmartExtract()
                val senderLabel = env.senderName.ifBlank { fromRole }

                val tag = buildString {
                    append("clipSYNC • ")
                    append(senderLabel)
                    if (env.ghostSec > 0) append(" • GHOST ${env.ghostSec}s")
                    else if (isImage) append(" • Image")
                    else if (isHandoff) append(" • Handoff")
                    else if (smart.otp != null) append(" • OTP ${smart.otp}")
                    else if (smart.url != null) append(" • Link")
                }

                val header = TextView(themedCtx).apply {
                    this.text = tag
                    setTextColor(accentColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                    typeface = Typeface.MONOSPACE
                }
                root.addView(header)

                if (isImage) {
                    val bmp = ClipImageHelper.decodeBase64(env.body)
                    if (bmp != null) {
                        val iv = ImageView(themedCtx).apply {
                            setImageBitmap(bmp)
                            scaleType = ImageView.ScaleType.CENTER_CROP
                            layoutParams = LinearLayout.LayoutParams(
                                LinearLayout.LayoutParams.MATCH_PARENT,
                                dp(140)
                            ).apply {
                                topMargin = dp(8)
                                bottomMargin = dp(10)
                            }
                        }
                        root.addView(iv)
                    }
                } else {
                    val body = TextView(themedCtx).apply {
                        this.text = env.body.replace("\n", " ").take(180)
                        setTextColor(onSurface)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                        maxLines = 2
                        ellipsize = TextUtils.TruncateAt.END
                        setPadding(0, dp(6), 0, dp(12))
                    }
                    root.addView(body)
                }

                val btnRow = LinearLayout(themedCtx).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.END
                }

                val dismissBtn = Button(themedCtx).apply {
                    this.text = "Dismiss"
                    isAllCaps = false
                    minWidth = 0
                    minimumWidth = 0
                    minHeight = dp(36)
                    minimumHeight = dp(36)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                    setPadding(dp(10), dp(4), dp(10), dp(4))
                    setTextColor(onSurfaceVariant)
                    setBackgroundColor(Color.TRANSPARENT)
                    setOnClickListener { dismiss(context) }
                }
                btnRow.addView(dismissBtn)

                if (isImage) {
                    val saveBtn = Button(themedCtx).apply {
                        this.text = "Save Image"
                        isAllCaps = false
                        setTypeface(null, Typeface.BOLD)
                        setTextColor(onPrimary)
                        background = GradientDrawable().apply {
                            setColor(accentColor)
                            cornerRadius = dp(999).toFloat()
                        }
                        minWidth = 0; minimumWidth = 0; minHeight = dp(36); minimumHeight = dp(36); setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f); setPadding(dp(16), dp(4), dp(16), dp(4))
                        setOnClickListener {
                            val ok = ClipImageHelper.saveBase64ToGallery(context, env.body)
                            Toast.makeText(
                                context,
                                if (ok) "Saved to Pictures/clipSYNC" else "Save failed",
                                Toast.LENGTH_SHORT
                            ).show()
                            dismiss(context)
                        }
                    }
                    btnRow.addView(saveBtn)
                } else {
                    if (smart.url != null) {
                        val openBtn = Button(themedCtx).apply {
                            this.text = if (isHandoff) "Open Now" else "Open"
                            isAllCaps = false
                            setTypeface(null, Typeface.BOLD)
                            setTextColor(onTonal)
                            background = GradientDrawable().apply {
                                setColor(tonalBg)
                                cornerRadius = dp(999).toFloat()
                            }
                            minWidth = 0; minimumWidth = 0; minHeight = dp(36); minimumHeight = dp(36); setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f); setPadding(dp(14), dp(4), dp(14), dp(4))
                            layoutParams = LinearLayout.LayoutParams(
                                LinearLayout.LayoutParams.WRAP_CONTENT,
                                LinearLayout.LayoutParams.WRAP_CONTENT
                            ).apply { marginEnd = dp(8) }
                            setOnClickListener {
                                try {
                                    context.startActivity(
                                        Intent(Intent.ACTION_VIEW, Uri.parse(smart.url)).apply {
                                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                        }
                                    )
                                } catch (_: Exception) {
                                }
                                dismiss(context)
                            }
                        }
                        btnRow.addView(openBtn)
                    } else if (smart.otp != null) {
                        val otpBtn = Button(themedCtx).apply {
                            this.text = "Type OTP"
                            isAllCaps = false
                            setTypeface(null, Typeface.BOLD)
                            setTextColor(onTonal)
                            background = GradientDrawable().apply {
                                setColor(tonalBg)
                                cornerRadius = dp(999).toFloat()
                            }
                            minWidth = 0; minimumWidth = 0; minHeight = dp(36); minimumHeight = dp(36); setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f); setPadding(dp(14), dp(4), dp(14), dp(4))
                            layoutParams = LinearLayout.LayoutParams(
                                LinearLayout.LayoutParams.WRAP_CONTENT,
                                LinearLayout.LayoutParams.WRAP_CONTENT
                            ).apply { marginEnd = dp(8) }
                            setOnClickListener {
                                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                ClipSyncService.markLocallyApplied(smart.otp)
                                cm.setPrimaryClip(ClipData.newPlainText("clipSYNC OTP", smart.otp))
                                Toast.makeText(context, "OTP ${smart.otp} copied", Toast.LENGTH_SHORT).show()
                                Thread {
                                    RootHelper.injectText(smart.otp) || ClipAccessibilityService.pasteIntoFocusedNode(smart.otp)
                                }.start()
                                dismiss(context)
                            }
                        }
                        btnRow.addView(otpBtn)
                    }

                    val copyBtn = Button(themedCtx).apply {
                        this.text = "Copy"
                        isAllCaps = false
                        setTypeface(null, Typeface.BOLD)
                        setTextColor(onPrimary)
                        background = GradientDrawable().apply {
                            setColor(accentColor)
                            cornerRadius = dp(999).toFloat()
                        }
                        minWidth = 0; minimumWidth = 0; minHeight = dp(36); minimumHeight = dp(36); setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f); setPadding(dp(16), dp(4), dp(16), dp(4))
                        setOnClickListener {
                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            ClipSyncService.markLocallyApplied(env.body)
                            cm.setPrimaryClip(ClipData.newPlainText("clipSYNC", env.body))
                            Toast.makeText(context, "Copied to clipboard", Toast.LENGTH_SHORT).show()
                            dismiss(context)
                        }
                    }
                    btnRow.addView(copyBtn)
                }

                root.addView(btnRow)

                val params = WindowManager.LayoutParams(
                    WindowManager.LayoutParams.MATCH_PARENT,
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                        WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                    PixelFormat.TRANSLUCENT
                ).apply {
                    gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                    y = dp(48)
                    horizontalMargin = 0.04f
                }

                wm.addView(root, params)
                currentView = root
                root.animate().alpha(1f).translationY(0f).setDuration(220L).start()

                val r = Runnable { dismiss(context) }
                dismissRunnable = r
                mainHandler.postDelayed(r, if (isImage) 9_000L else 6_500L)
            } catch (_: Exception) {
            }
        }
    }

    fun dismiss(context: Context) {
        dismissRunnable?.let { mainHandler.removeCallbacks(it) }
        dismissRunnable = null
        currentView?.let { v ->
            try {
                val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
                wm.removeView(v)
            } catch (_: Exception) {
            }
            currentView = null
        }
    }
}
