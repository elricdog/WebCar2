package com.kododake.aabrowser.web

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.webkit.JavascriptInterface
import android.webkit.WebView
import org.json.JSONException
import org.json.JSONObject
import java.lang.ref.WeakReference
import java.util.Locale

/**
 * Bridges the Web Speech Synthesis API (window.speechSynthesis) to Android's
 * native TextToSpeech engine. The JS polyfill is injected on every page load
 * (see ConfiguredWebView.onPageFinished) and routes all speak/cancel/getVoices
 * calls to @JavascriptInterface methods here, which then drive the TTS service.
 *
 * Events flow back to JS via webView.evaluateJavascript("window.__tts_event(...)").
 */
class SpeechSynthesisBridge(webView: WebView, private val carMode: Boolean = false) {

    private val webViewRef = WeakReference(webView)
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private val appContext: Context = webView.context.applicationContext
    private var audioManager: AudioManager? = null
    private var focusRequest: AudioFocusRequest? = null

    // Calls that arrived before TTS was initialised are queued and flushed on init.
    private val pendingQueue = ArrayDeque<() -> Unit>()

    // Audio attributes used for TTS in car mode — USAGE_MEDIA so it routes through
    // the same path as WebView audio (which Android Auto already sends to the car).
    private val carAudioAttrs = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()

    init {
        if (carMode) {
            audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        }
        tts = TextToSpeech(appContext) { status ->
            ttsReady = status == TextToSpeech.SUCCESS
            if (ttsReady) {
                if (carMode) {
                    tts?.setAudioAttributes(carAudioAttrs)
                }
                tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) = dispatch("start", utteranceId)
                    override fun onDone(utteranceId: String?) {
                        abandonAudioFocus()
                        dispatch("end", utteranceId)
                    }
                    override fun onError(utteranceId: String) {
                        abandonAudioFocus()
                        dispatch("error", utteranceId)
                    }
                })
                val queued = pendingQueue.toList()
                pendingQueue.clear()
                webViewRef.get()?.post { queued.forEach { it() } }
            }
        }
    }

    @JavascriptInterface
    fun speak(utteranceJson: String) {
        val obj = try { JSONObject(utteranceJson) } catch (_: JSONException) { return }
        val text = obj.optString("text").ifBlank { return }
        val lang  = obj.optString("lang", "")
        val rate  = obj.optDouble("rate",  1.0).toFloat()
        val pitch = obj.optDouble("pitch", 1.0).toFloat()
        val uttId = obj.optString("id", "tts_0")

        val webView = webViewRef.get() ?: return
        webView.post {
            if (ttsReady) speakInternal(text, lang, rate, pitch, uttId)
            else pendingQueue.add { speakInternal(text, lang, rate, pitch, uttId) }
        }
    }

    @JavascriptInterface
    fun cancel() {
        webViewRef.get()?.post {
            tts?.stop()
            abandonAudioFocus()
        }
    }

    @JavascriptInterface
    fun getVoicesJson(): String {
        if (!ttsReady) return "[]"
        val lang = runCatching {
            tts?.defaultVoice?.locale?.toLanguageTag()
                ?: Locale.getDefault().toLanguageTag()
        }.getOrDefault(Locale.getDefault().toLanguageTag())
        return """[{"name":"Android TTS","lang":"$lang","default":true,"localService":true,"voiceURI":"android"}]"""
    }

    fun destroy() {
        abandonAudioFocus()
        tts?.run { stop(); shutdown() }
        tts = null
    }

    // ── Private helpers ───────────────────────────────────────────────────────

    private fun requestAudioFocus() {
        if (!carMode) return
        val am = audioManager ?: return
        val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
            .setAudioAttributes(carAudioAttrs)
            .setOnAudioFocusChangeListener { /* nothing — we finish and release */ }
            .build()
        focusRequest = req
        am.requestAudioFocus(req)
    }

    private fun abandonAudioFocus() {
        if (!carMode) return
        focusRequest?.let { audioManager?.abandonAudioFocusRequest(it) }
        focusRequest = null
    }

    private fun speakInternal(text: String, lang: String, rate: Float, pitch: Float, uttId: String) {
        val engine = tts ?: return
        if (lang.isNotBlank()) {
            val locale = parseLocale(lang)
            val result = engine.setLanguage(locale)
            if (result == TextToSpeech.LANG_MISSING_DATA || result == TextToSpeech.LANG_NOT_SUPPORTED) {
                engine.setLanguage(Locale.getDefault())
            }
        }
        engine.setSpeechRate(rate.coerceIn(0.1f, 10f))
        engine.setPitch(pitch.coerceIn(0.1f, 2f))
        requestAudioFocus()
        engine.speak(text, TextToSpeech.QUEUE_ADD, Bundle(), uttId)
    }

    private fun dispatch(eventType: String, uttId: String?) {
        val webView = webViewRef.get() ?: return
        val safeId = (uttId ?: "").replace("'", "\\'")
        webView.post {
            webView.evaluateJavascript(
                "window.__tts_event&&window.__tts_event('$eventType','$safeId')", null
            )
        }
    }

    private fun parseLocale(lang: String): Locale = runCatching {
        Locale.forLanguageTag(lang).takeIf { it.language.isNotBlank() } ?: Locale.getDefault()
    }.getOrDefault(Locale.getDefault())

    companion object {
        const val BRIDGE_OBJECT_NAME = "_TTSBridgeChannel"

        /**
         * Injected on every page load. Overrides window.speechSynthesis,
         * window.SpeechSynthesisUtterance, and window.SpeechSynthesisVoice
         * using the native Android TTS bridge object.
         */
        val POLYFILL_JS = """
(function(){
    if(window.__tts_polyfill)return;
    window.__tts_polyfill=true;
    var bridge=window.$BRIDGE_OBJECT_NAME;
    if(!bridge)return;
    var _map={},_seq=0;
    function SSV(){this.name='';this.lang='';this['default']=false;this.localService=true;this.voiceURI='';}
    function SSU(text){
        this.text=text||'';this.lang='';this.pitch=1;this.rate=1;this.volume=1;
        this.voice=null;this.onstart=null;this.onend=null;this.onerror=null;
        this.onboundary=null;this.onmark=null;this.onpause=null;this.onresume=null;
        this._id='tts_'+(++_seq);
    }
    SSU.prototype.addEventListener=function(t,f){this['on'+t]=f;};
    SSU.prototype.removeEventListener=function(t,f){if(this['on'+t]===f)this['on'+t]=null;};
    var _synth={
        speaking:false,pending:false,paused:false,onvoiceschanged:null,
        speak:function(u){
            if(!(u instanceof SSU))return;
            _map[u._id]=u;_synth.pending=true;
            try{bridge.speak(JSON.stringify({text:u.text,lang:u.lang||'',rate:u.rate||1,pitch:u.pitch||1,volume:u.volume||1,id:u._id}));}
            catch(e){delete _map[u._id];}
        },
        cancel:function(){_map={};_synth.speaking=false;_synth.pending=false;try{bridge.cancel();}catch(e){}},
        pause:function(){_synth.paused=true;try{bridge.cancel();}catch(e){}},
        resume:function(){_synth.paused=false;},
        getVoices:function(){
            try{
                return JSON.parse(bridge.getVoicesJson()).map(function(v){
                    var sv=new SSV();sv.name=v.name;sv.lang=v.lang;
                    sv['default']=v['default']||false;sv.localService=v.localService;sv.voiceURI=v.voiceURI;
                    return sv;
                });
            }catch(e){return[];}
        }
    };
    window.__tts_event=function(type,id){
        var u=_map[id];if(!u)return;
        if(type==='start'){_synth.speaking=true;_synth.pending=false;}
        else if(type==='end'||type==='error'){_synth.speaking=false;_synth.pending=false;delete _map[id];}
        var fn=u['on'+type];if(fn)try{fn(new Event(type));}catch(e){}
    };
    window.SpeechSynthesisVoice=SSV;
    window.SpeechSynthesisUtterance=SSU;
    window.speechSynthesis=_synth;
})();
        """.trimIndent()
    }
}
