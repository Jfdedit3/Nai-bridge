package fr.naibridge.app

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.graphics.Color
import android.view.ViewGroup
import android.widget.Button
import android.widget.CheckBox
import android.widget.DatePicker
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONObject
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.temporal.ChronoUnit

/** Same declaration as AgeConfirmation.cs: status kept 30 days, not an identity check. */
object AgeConfirmation {
    private fun file(context: Context) = File(context.filesDir, "age-confirmation.json")

    fun isAdult(birth: LocalDate, today: LocalDate): Boolean =
        !birth.isAfter(today.minusYears(18)) && !birth.isBefore(today.minusYears(130))

    fun hasCurrentConfirmation(context: Context): Boolean = try {
        val f = file(context)
        if (!f.exists()) false else {
            val state = JSONObject(f.readText())
            val confirmed = Instant.parse(state.getString("confirmedUtc"))
            val now = Instant.now()
            state.optInt("version") == 1 && state.optBoolean("confirmedAdult") &&
                !confirmed.isAfter(now) && ChronoUnit.DAYS.between(confirmed, now) < 30 &&
                now.toEpochMilli() - confirmed.toEpochMilli() <= 30L * 24 * 3600 * 1000
        }
    } catch (_: Exception) { false }

    fun reset(context: Context) { file(context).delete() }

    fun confirm(activity: Activity, onResult: (Boolean) -> Unit) {
        if (hasCurrentConfirmation(activity)) { onResult(true); return }
        val pad = (16 * activity.resources.displayMetrics.density).toInt()
        val root = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL; setPadding(pad, pad, pad, pad) }
        root.addView(TextView(activity).apply {
            text = "Cette application donne accès à des sources réservées aux adultes. Indiquez votre date de naissance. Seul le statut de confirmation est conservé localement pendant 30 jours. Il s’agit d’une déclaration, pas d’une vérification d’identité."
        })
        val today = LocalDate.now()
        var chosen: LocalDate? = null
        val picker = DatePicker(activity).apply {
            maxDate = System.currentTimeMillis()
            minDate = today.minusYears(130).toEpochDay() * 86_400_000L
            init(today.year - 20, today.monthValue - 1, today.dayOfMonth) { _, y, m, d -> chosen = LocalDate.of(y, m + 1, d) }
        }
        root.addView(picker, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        val attest = CheckBox(activity).apply { text = "Je certifie avoir au moins 18 ans." }
        root.addView(attest)
        val status = TextView(activity).apply { setTextColor(Color.rgb(220, 80, 80)) }
        root.addView(status)
        val scroll = android.widget.ScrollView(activity).apply { addView(root) }
        val dialog = AlertDialog.Builder(activity)
            .setTitle("Accès réservé aux personnes majeures (18+)")
            .setView(scroll)
            .setCancelable(false)
            .setPositiveButton("Confirmer", null)
            .setNegativeButton("Quitter") { _, _ -> onResult(false) }
            .create()
        dialog.setOnShowListener {
            val accept: Button = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
            fun update() {
                val birth = chosen
                val adult = birth != null && isAdult(birth, LocalDate.now())
                accept.isEnabled = adult && attest.isChecked
                status.text = when {
                    birth == null -> "Choisissez votre date de naissance."
                    !adult -> "Accès refusé : âge inférieur à 18 ans."
                    else -> ""
                }
            }
            picker.setOnDateChangedListener { _, y, m, d -> chosen = LocalDate.of(y, m + 1, d); update() }
            attest.setOnCheckedChangeListener { _, _ -> update() }
            update()
            accept.setOnClickListener {
                val birth = chosen ?: return@setOnClickListener
                if (!isAdult(birth, LocalDate.now()) || !attest.isChecked) return@setOnClickListener
                try {
                    file(activity).writeText(JSONObject().put("version", 1).put("confirmedAdult", true)
                        .put("confirmedUtc", Instant.now().toString()).toString())
                    dialog.dismiss()
                    onResult(true)
                } catch (e: Exception) {
                    status.text = "Impossible d’enregistrer la confirmation : " + e.message
                }
            }
        }
        dialog.show()
    }
}
