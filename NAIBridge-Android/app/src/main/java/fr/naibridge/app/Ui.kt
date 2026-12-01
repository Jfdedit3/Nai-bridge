package fr.naibridge.app

import android.app.AlertDialog
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Spinner
import android.widget.TextView
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/** Small helpers for the programmatic, dark UI (same palette as the Windows app). */
object Ui {
    val BG = Color.rgb(23, 21, 26)
    val PANEL = Color.rgb(35, 32, 40)
    val FIELD = Color.rgb(27, 26, 32)
    val BUTTON = Color.rgb(49, 46, 57)
    val BORDER = Color.rgb(85, 82, 94)
    val GREEN = Color.rgb(41, 104, 80)
    val ACCENT = Color.rgb(255, 113, 62)
    val TEXT = Color.rgb(245, 245, 245)
    val MUTED = Color.rgb(160, 158, 166)
    val ASSISTANT = Color.rgb(156, 211, 183)
    val USER = Color.rgb(157, 201, 255)

    fun dp(context: Context, v: Int) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), context.resources.displayMetrics).toInt()

    fun box(color: Int, border: Int = BORDER, radius: Int = 12) = GradientDrawable().apply {
        setColor(color); cornerRadius = radius.toFloat(); setStroke(2, border)
    }

    fun button(context: Context, label: String, color: Int = BUTTON, onClick: (View) -> Unit): Button = Button(context).apply {
        text = label
        isAllCaps = false
        setTextColor(TEXT)
        textSize = 13f
        background = box(color)
        minHeight = dp(context, 38); minimumHeight = dp(context, 38)
        minWidth = 0; minimumWidth = 0
        setPadding(dp(context, 10), 0, dp(context, 10), 0)
        setOnClickListener(onClick)
    }

    fun text(context: Context, value: String = "", size: Float = 13f, color: Int = TEXT, bold: Boolean = false) = TextView(context).apply {
        text = value; textSize = size; setTextColor(color)
        if (bold) setTypeface(typeface, Typeface.BOLD)
    }

    fun edit(context: Context, hint: String = "", lines: Int = 1, password: Boolean = false) = EditText(context).apply {
        this.hint = hint
        setHintTextColor(MUTED)
        setTextColor(TEXT)
        textSize = 14f
        background = box(FIELD)
        setPadding(dp(context, 10), dp(context, 8), dp(context, 10), dp(context, 8))
        if (password) inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        else if (lines > 1) {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            minLines = lines; maxLines = lines * 3; gravity = Gravity.TOP or Gravity.START
            isVerticalScrollBarEnabled = true
        } else inputType = InputType.TYPE_CLASS_TEXT
    }

    fun row(context: Context, vararg views: View) = FlowRow(context).apply { views.forEach { addView(it) } }

    fun <T> spinner(context: Context, items: List<T>): Spinner = Spinner(context).apply {
        adapter = darkAdapter(context, items)
        background = box(FIELD)
    }

    fun <T> darkAdapter(context: Context, items: List<T>) = object : ArrayAdapter<T>(context, android.R.layout.simple_spinner_item, items) {
        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View =
            (super.getView(position, convertView, parent) as TextView).apply { setTextColor(TEXT); textSize = 13f; setPadding(dp(context, 10), dp(context, 10), dp(context, 10), dp(context, 10)) }
        override fun getDropDownView(position: Int, convertView: View?, parent: ViewGroup): View =
            (super.getDropDownView(position, convertView, parent) as TextView).apply { setTextColor(TEXT); setBackgroundColor(PANEL); textSize = 13f; setPadding(dp(context, 12), dp(context, 12), dp(context, 12), dp(context, 12)) }
    }.apply { setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item) }

    fun vertical(context: Context) = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }

    fun lp(w: Int = ViewGroup.LayoutParams.MATCH_PARENT, h: Int = ViewGroup.LayoutParams.WRAP_CONTENT, weight: Float = 0f, top: Int = 0) =
        LinearLayout.LayoutParams(w, h, weight).apply { topMargin = top }

    suspend fun confirm(context: Context, title: String, message: String, yes: String = "Oui", no: String = "Non"): Boolean =
        suspendCancellableCoroutine { c ->
            val dialog = AlertDialog.Builder(context).setTitle(title).setMessage(message)
                .setPositiveButton(yes) { _, _ -> if (c.isActive) c.resume(true) }
                .setNegativeButton(no) { _, _ -> if (c.isActive) c.resume(false) }
                .setOnCancelListener { if (c.isActive) c.resume(false) }
                .show()
            c.invokeOnCancellation { dialog.dismiss() }
        }

    fun info(context: Context, title: String, message: String) {
        AlertDialog.Builder(context).setTitle(title).setMessage(message).setPositiveButton("OK", null).show()
    }
}

/** Wrapping horizontal layout for button rows. */
class FlowRow(context: Context) : ViewGroup(context) {
    private val gap = Ui.dp(context, 6)
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val maxWidth = MeasureSpec.getSize(widthMeasureSpec).let { if (it == 0) Int.MAX_VALUE else it } - paddingLeft - paddingRight
        var x = 0; var y = 0; var rowHeight = 0; var widest = 0
        for (i in 0 until childCount) {
            val child = getChildAt(i)
            if (child.visibility == GONE) continue
            measureChild(child, MeasureSpec.makeMeasureSpec(maxWidth, MeasureSpec.AT_MOST), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
            if (x > 0 && x + child.measuredWidth > maxWidth) { x = 0; y += rowHeight + gap; rowHeight = 0 }
            x += child.measuredWidth + gap
            widest = maxOf(widest, x)
            rowHeight = maxOf(rowHeight, child.measuredHeight)
        }
        val width = if (MeasureSpec.getMode(widthMeasureSpec) == MeasureSpec.EXACTLY) MeasureSpec.getSize(widthMeasureSpec) else minOf(widest + paddingLeft + paddingRight, MeasureSpec.getSize(widthMeasureSpec))
        setMeasuredDimension(width, y + rowHeight + paddingTop + paddingBottom)
    }
    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val maxWidth = r - l - paddingLeft - paddingRight
        var x = 0; var y = 0; var rowHeight = 0
        for (i in 0 until childCount) {
            val child = getChildAt(i)
            if (child.visibility == GONE) continue
            if (x > 0 && x + child.measuredWidth > maxWidth) { x = 0; y += rowHeight + gap; rowHeight = 0 }
            child.layout(paddingLeft + x, paddingTop + y, paddingLeft + x + child.measuredWidth, paddingTop + y + child.measuredHeight)
            x += child.measuredWidth + gap
            rowHeight = maxOf(rowHeight, child.measuredHeight)
        }
    }
}
