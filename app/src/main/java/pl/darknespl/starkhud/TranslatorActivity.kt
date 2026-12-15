package pl.darknespl.starkhud

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.speech.RecognizerIntent
import android.speech.tts.TextToSpeech
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.Translator
import com.google.mlkit.nl.translate.TranslatorOptions
import java.util.Locale

/** "Tryb dyplomaty": live two-way speech translation, face to face. */
class TranslatorActivity : Activity() {

    class Lang(val code: String, val tag: String, val name: String, val speakLabel: String)

    companion object {
        const val REQ_PL = 41
        const val REQ_FOREIGN = 42
        val LANGS = listOf(
            Lang(TranslateLanguage.ENGLISH, "en-GB", "ANGIELSKI", "TAP TO SPEAK"),
            Lang(TranslateLanguage.GERMAN, "de-DE", "NIEMIECKI", "TIPPEN UND SPRECHEN"),
            Lang(TranslateLanguage.UKRAINIAN, "uk-UA", "UKRAIŃSKI", "НАТИСНІТЬ І ГОВОРІТЬ"),
            Lang(TranslateLanguage.SPANISH, "es-ES", "HISZPAŃSKI", "TOCA Y HABLA"),
            Lang(TranslateLanguage.FRENCH, "fr-FR", "FRANCUSKI", "TOUCHEZ ET PARLEZ"),
            Lang(TranslateLanguage.ITALIAN, "it-IT", "WŁOSKI", "TOCCA E PARLA")
        )
    }

    private lateinit var prefs: Prefs
    private var lang = LANGS[0]
    private var toForeign: Translator? = null
    private var toPolish: Translator? = null
    private var ready = false
    private var tts: TextToSpeech? = null
    private lateinit var topText: TextView
    private lateinit var bottomText: TextView
    private lateinit var status: TextView
    private lateinit var chips: LinearLayout
    private lateinit var foreignBtn: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Fonts.init(this)
        prefs = Prefs(this)
        Holo.apply(prefs.theme)
        window.statusBarColor = Holo.BG
        tts = TextToSpeech(this) { }
        applyStatusBar(prefs.hideStatusBar)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Holo.BG)
            setPadding(dp(14), dp(14), dp(14), dp(18))
        }

        // top half: for the other person (rotated)
        val top = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            rotation = 180f
            background = Holo.frame(this@TranslatorActivity, 0x10)
            setPadding(dp(16), dp(14), dp(16), dp(14))
        }
        foreignBtn = bigButton("") { listen(false) }
        top.addView(foreignBtn, LinearLayout.LayoutParams(Holo.MATCH, Holo.WRAP))
        topText = Holo.label(this, "", 22f, Holo.WHITE).apply { setPadding(0, dp(12), 0, 0) }
        top.addView(ScrollView(this).apply { addView(topText) }, LinearLayout.LayoutParams(Holo.MATCH, 0, 1f))
        root.addView(top, LinearLayout.LayoutParams(Holo.MATCH, 0, 1f))

        // middle bar
        val mid = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(10), 0, dp(10))
        }
        val head = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        head.addView(Holo.label(this, "TRYB DYPLOMATY  //  J.A.R.V.I.S.", 12f, Holo.SOFT).apply { letterSpacing = 0.12f }, LinearLayout.LayoutParams(0, Holo.WRAP, 1f))
        head.addView(Holo.label(this, "[ X ]", 15f).apply {
            setPadding(dp(10), dp(4), dp(4), dp(4))
            setOnClickListener { finish() }
        })
        mid.addView(head)
        chips = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        mid.addView(android.widget.HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            setPadding(0, dp(8), 0, dp(4))
            addView(chips)
        })
        status = Holo.label(this, "", 12f, Holo.CYAN)
        mid.addView(status)
        root.addView(mid)

        // bottom half: for the user
        val bottom = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = Holo.frame(this@TranslatorActivity, 0x10)
            setPadding(dp(16), dp(14), dp(16), dp(14))
        }
        bottomText = Holo.label(this, "Stuknij przycisk i mów po polsku. Druga osoba ma swój przycisk u góry, odwrócony do niej.", 18f, Holo.WHITE)
        bottom.addView(ScrollView(this).apply { addView(bottomText) }, LinearLayout.LayoutParams(Holo.MATCH, 0, 1f))
        bottom.addView(bigButton("MÓWIĘ PO POLSKU") { listen(true) }, LinearLayout.LayoutParams(Holo.MATCH, Holo.WRAP))
        root.addView(bottom, LinearLayout.LayoutParams(Holo.MATCH, 0, 1f))

        setContentView(root)
        selectLang(0)
    }

    override fun onDestroy() {
        toForeign?.close()
        toPolish?.close()
        tts?.shutdown()
        super.onDestroy()
    }

    private fun bigButton(text: String, action: () -> Unit): TextView {
        return Holo.label(this, text, 16f, Holo.BG, Fonts.display).apply {
            gravity = Gravity.CENTER
            setPadding(dp(10), dp(16), dp(10), dp(16))
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(Holo.CYAN)
                cornerRadius = 10f * resources.displayMetrics.density
            }
            setOnClickListener {
                performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                action()
            }
        }
    }

    private fun selectLang(i: Int) {
        lang = LANGS[i]
        ready = false
        toForeign?.close()
        toPolish?.close()
        toForeign = Translation.getClient(
            TranslatorOptions.Builder().setSourceLanguage(TranslateLanguage.POLISH).setTargetLanguage(lang.code).build()
        )
        toPolish = Translation.getClient(
            TranslatorOptions.Builder().setSourceLanguage(lang.code).setTargetLanguage(TranslateLanguage.POLISH).build()
        )
        foreignBtn.text = lang.speakLabel
        buildChips()
        status.text = "Przygotowuję moduł językowy: ${lang.name}… (za pierwszym razem pobieranie ~30 MB)"
        val a = toForeign
        val b = toPolish
        a?.downloadModelIfNeeded()?.addOnSuccessListener {
            b?.downloadModelIfNeeded()?.addOnSuccessListener {
                if (lang.code == LANGS[i].code) {
                    ready = true
                    status.text = "Gotowe  ·  polski ↔ ${lang.name.lowercase(Locale("pl", "PL"))}  ·  działa offline"
                }
            }?.addOnFailureListener { e -> status.text = "Błąd pobierania: ${e.message}" }
        }?.addOnFailureListener { e -> status.text = "Błąd pobierania: ${e.message}" }
    }

    private fun buildChips() {
        chips.removeAllViews()
        for ((i, l) in LANGS.withIndex()) {
            val sel = l.code == lang.code
            val c = Holo.label(this, l.name, 12f, if (sel) Holo.WHITE else Holo.SOFT).apply {
                background = Holo.frame(this@TranslatorActivity, if (sel) 0x44 else 0x0C, if (sel) Holo.CYAN else Holo.LINE)
                setPadding(dp(12), dp(7), dp(12), dp(7))
                setOnClickListener { selectLang(i) }
            }
            val lp = LinearLayout.LayoutParams(Holo.WRAP, Holo.WRAP)
            lp.marginEnd = dp(8)
            chips.addView(c, lp)
        }
    }

    private fun listen(polish: Boolean) {
        if (!ready) {
            status.text = "Chwileczkę, moduł językowy jeszcze się pobiera…"
            return
        }
        tts?.stop()
        val i = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, if (polish) "pl-PL" else lang.tag)
            .putExtra(RecognizerIntent.EXTRA_PROMPT, if (polish) "Mów po polsku…" else lang.speakLabel)
        try {
            @Suppress("DEPRECATION")
            startActivityForResult(i, if (polish) REQ_PL else REQ_FOREIGN)
        } catch (_: Exception) {
            status.text = "Rozpoznawanie mowy jest niedostępne."
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK) return
        val said = data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull() ?: return
        val polish = requestCode == REQ_PL
        val tr = (if (polish) toForeign else toPolish) ?: return
        status.text = "Tłumaczę…"
        tr.translate(said).addOnSuccessListener { out ->
            status.text = "Gotowe  ·  polski ↔ ${lang.name.lowercase(Locale("pl", "PL"))}"
            if (polish) {
                bottomText.text = "Ty:  $said"
                topText.text = out
                speak(out, Locale.forLanguageTag(lang.tag))
            } else {
                topText.text = said
                bottomText.text = "Rozmówca:  $out"
                speak(out, Locale("pl", "PL"))
            }
        }.addOnFailureListener { e -> status.text = "Błąd tłumaczenia: ${e.message}" }
    }

    private fun speak(text: String, locale: Locale) {
        val t = tts ?: return
        try {
            t.setLanguage(locale)
            t.speak(text, TextToSpeech.QUEUE_FLUSH, null, "tr")
        } catch (_: Exception) {
        }
    }
}
