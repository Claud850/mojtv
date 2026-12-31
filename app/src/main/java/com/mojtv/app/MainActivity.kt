package com.mojtv.app

import android.app.Activity
import android.app.AlertDialog
import android.widget.AbsListView
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.Editable
import android.text.InputType
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.BaseAdapter
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.GridView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.SeekBar
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.PlayerView
import coil.load
import org.json.JSONArray
import org.json.JSONObject
import androidx.core.content.FileProvider
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.concurrent.ConcurrentHashMap
import java.util.Date
import java.util.Locale

class MainActivity : Activity() {
    private lateinit var player: ExoPlayer
    private lateinit var playerView: PlayerView
    private lateinit var osd: TextView
    private lateinit var osdBox: LinearLayout
    private lateinit var osdLogo: ImageView
    private lateinit var status: TextView
    private lateinit var controls: LinearLayout
    private lateinit var btnPlay: TextView
    private lateinit var btnFav: TextView
    private lateinit var menuPanel: LinearLayout
    private lateinit var list: ListView
    private lateinit var search: EditText
    private lateinit var groupSpinner: Spinner
    private lateinit var plSpinner: Spinner

    private class PlRef(
        val id: String, val name: String, val url: String,
        val type: String = "m3u", val server: String = "", val user: String = "", val pass: String = ""
    )
    private class VodCat(val pl: PlRef, val id: String, val name: String)
    private class Ep(val title: String, val url: String, val season: Int, val num: Int)
    private class Row(val logo: ImageView, val title: TextView, val sub: TextView, val star: TextView)

    private var plists = listOf<PlRef>()
    private var plIdx = 0
    private var loadedIdx = -1
    private val cache = ConcurrentHashMap<Int, Parsed>()
    private var all = listOf<Channel>()
    private var shown = listOf<Channel>()
    private var groups = listOf<String>()
    private var current = -1
    private var triedHls = false
    private var resizeIdx = 0
    private val resizeModes = intArrayOf(0, 3, 4) // fit, fill, zoom
    private val resizeNames = arrayOf("Prilagodi", "Ispuni", "Zumiraj")

    private var favs = HashSet<String>()
    private var toTop = false
    private lateinit var epgBox: ListView
    private var epgItems = listOf<Epg.Prog>()
    private var epgFrom = 0
    private var firstMenu = true
    private var pin = ""
    private var locked = listOf<String>()
    private var epgUrl = ""
    private var unlocked = false
    private var blocked = false
    private var errorState = false
    private var mergeMode = true
    private var dedupeMode = 1
    private var rulesVer = ""
    private var serverCat = ""
    private var reloading = false
    private var rawLists = listOf<List<Channel>>()
    private var epgFromList = ""
    private var hiddenGroups = setOf<String>()
    private var hiddenCh = setOf<String>()
    private var order = listOf<String>()
    private var alias = mapOf<String, String>()
    private var moveMap = mapOf<String, List<String>>()
    private var exclSet = setOf<String>()
    private var srcIdx = 0
    private var vodEnabled = true
    private var seriesEnabled = true
    private var serMode = false
    private var serCats = listOf<VodCat>()
    private lateinit var btnMov: TextView
    private lateinit var btnSer: TextView
    private var vodMenu = false
    private var vodMode = false
    private var vodItem: Channel? = null
    private var vodCats = listOf<VodCat>()
    private var vodItems = listOf<Channel>()
    private val vodCache = ConcurrentHashMap<String, List<Channel>>()
    private lateinit var modeRow: LinearLayout
    private lateinit var btnRow: LinearLayout
    private lateinit var seekRow: LinearLayout
    private lateinit var seekBar: SeekBar
    private lateinit var seekTime: TextView
    private lateinit var btnSearch: TextView
    private lateinit var viewRow: LinearLayout
    private lateinit var grid: GridView
    private val viewBtns = ArrayList<TextView>()
    private var vodView = 1 // 0 popis, 1 minijature, 2 posteri
    private val posterAdapter = PosterAdapter()
    private var failRounds = 0
    private var gaveUp = false
    private val reportedFails = HashSet<String>()
    private var userAgent = ""

    private val h = Handler(Looper.getMainLooper())
    private val tf = SimpleDateFormat("HH:mm", Locale.getDefault())
    private val adapter = ChAdapter()
    private val prefs by lazy { getSharedPreferences("p", MODE_PRIVATE) }

    private val hideOsd = Runnable { osdBox.visibility = View.GONE }
    private val hideControls = Runnable { controls.visibility = View.GONE }
    private val retry = Runnable {
        if (current >= 0 && !blocked) {
            triedHls = false; srcIdx = 0
            all.getOrNull(current)?.let { startUrl(it.url, false) }
        }
    }
    private val beat = object : Runnable {
        override fun run() {
            Thread {
                try {
                    val r = get(beatUrl())
                    ui { onBeat(r.first, r.second) }
                } catch (e: Exception) {
                }
            }.start()
            h.postDelayed(this, 60000)
        }
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun ui(f: () -> Unit) = runOnUiThread { f() }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        favs = HashSet<String>(prefs.getStringSet("fav", HashSet<String>()) ?: HashSet<String>())
        vodView = prefs.getInt("vodview2", 2).coerceIn(0, 2)
        buildUi()
        val dsf = DataSource.Factory {
            val f = DefaultHttpDataSource.Factory().setAllowCrossProtocolRedirects(true)
            if (userAgent.isNotEmpty()) f.setUserAgent(userAgent)
            f.createDataSource()
        }
        player = ExoPlayer.Builder(this).setMediaSourceFactory(DefaultMediaSourceFactory(dsf)).build()
        playerView.player = player
        player.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) {
                if (blocked) return
                when (state) {
                    Player.STATE_BUFFERING -> setStatus("Učitavanje…")
                    Player.STATE_READY -> setStatus(null)
                }
            }
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                btnPlay.text = if (isPlaying) "⏸" else "▶"
            }
            override fun onVideoSizeChanged(v: VideoSize) {
                if (osdBox.visibility == View.VISIBLE) updateOsd()
            }
            override fun onPlayerError(e: PlaybackException) {
                if (blocked) return
                if (vodMode) {
                    setStatus("Film se ne može pustiti (" + e.errorCodeName + ")\nProvjeri pretplatu ili probaj drugi film.")
                    return
                }
                val ch = all.getOrNull(current) ?: return
                val urls = listOf(ch.url) + ch.alts
                val url = urls[srcIdx.coerceIn(0, urls.size - 1)]
                if (!triedHls) { triedHls = true; startUrl(url, true); return }
                if (srcIdx < urls.size - 1) {
                    srcIdx++; triedHls = false
                    setStatus("Rezervni izvor " + (srcIdx + 1) + "…")
                    startUrl(urls[srcIdx], false)
                    return
                }
                failRounds++
                if (failRounds >= 2) {
                    gaveUp = true
                    setStatus("Kanal ne radi (" + e.errorCodeName + ")\n" + hostOf(url) + "\nPrijavljen u panel. Prebaci na drugi kanal ili pritisni OK za ponovni pokušaj.")
                    reportFail(ch)
                    return
                }
                setStatus("Nema signala (" + e.errorCodeName + ")\n" + hostOf(url) + "\nPonovni pokušaj…")
                h.removeCallbacks(retry); h.postDelayed(retry, 6000)
            }
        })
        load()
        h.postDelayed(beat, 60000)
        h.postDelayed(vodTick, 1000)
    }

    // ---------------- UI ----------------
    private fun focusBg() = StateListDrawable().apply {
        addState(intArrayOf(android.R.attr.state_focused), ColorDrawable(0xFF3366FF.toInt()))
        addState(intArrayOf(), ColorDrawable(0x33FFFFFF))
    }

    private fun btn(t: String, onClick: () -> Unit) = TextView(this).apply {
        text = t; textSize = 20f; setTextColor(Color.WHITE); gravity = Gravity.CENTER
        setPadding(dp(16), dp(10), dp(16), dp(10)); background = focusBg()
        isFocusable = true; isClickable = true
        setOnClickListener { onClick(); keepControls() }
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            .apply { setMargins(dp(5), 0, dp(5), 0) }
    }

    private fun sbtn(t: String, onClick: () -> Unit): TextView = btn(t, onClick).apply {
        textSize = 13f
        setPadding(dp(10), dp(6), dp(10), dp(6))
        (layoutParams as LinearLayout.LayoutParams).setMargins(dp(3), dp(2), dp(3), dp(2))
    }

    private fun makeRow(): View {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(6), dp(8), dp(6))
        }
        val logo = ImageView(this).apply { scaleType = ImageView.ScaleType.FIT_CENTER }
        root.addView(logo, LinearLayout.LayoutParams(dp(44), dp(44)))
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val title = TextView(this).apply {
            textSize = 16f; setTextColor(Color.WHITE); setSingleLine(); ellipsize = TextUtils.TruncateAt.END
        }
        val sub = TextView(this).apply {
            textSize = 12f; setTextColor(0xFFAAAAAA.toInt()); setSingleLine(); ellipsize = TextUtils.TruncateAt.END
        }
        col.addView(title)
        col.addView(sub)
        root.addView(col, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            setMargins(dp(10), 0, dp(6), 0)
        })
        val star = TextView(this).apply { textSize = 18f; setTextColor(0xFFFFC107.toInt()) }
        root.addView(star)
        root.tag = Row(logo, title, sub, star)
        return root
    }

    private class Tile(val img: ImageView, val title: TextView)

    private val posterH: Int by lazy {
        val hdp = resources.displayMetrics.heightPixels / resources.displayMetrics.density
        dp(maxOf(96, minOf(190, (hdp * 0.30).toInt())))
    }
    private val posterW: Int by lazy { (posterH * 0.68).toInt() }

    private fun tileBg(): StateListDrawable {
        val sel = GradientDrawable().apply {
            setColor(0x554F8CFF.toInt()); setStroke(dp(3), 0xFF4F8CFF.toInt()); cornerRadius = dp(6).toFloat()
        }
        return StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_selected), sel)
            addState(intArrayOf(android.R.attr.state_focused), sel)
            addState(intArrayOf(), ColorDrawable(Color.TRANSPARENT))
        }
    }

    private fun makeTile(): View {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(4), dp(4), dp(4), dp(6)); background = tileBg()
        }
        val img = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP; setBackgroundColor(0xFF22262F.toInt())
        }
        root.addView(img, LinearLayout.LayoutParams(posterW, posterH))
        val title = TextView(this).apply {
            textSize = 11f; setTextColor(Color.WHITE); gravity = Gravity.CENTER_HORIZONTAL
            maxLines = if (posterH >= dp(150)) 2 else 1; ellipsize = TextUtils.TruncateAt.END
        }
        root.addView(title, LinearLayout.LayoutParams(posterW, ViewGroup.LayoutParams.WRAP_CONTENT))
        root.tag = Tile(img, title)
        return root
    }

    private inner class PosterAdapter : BaseAdapter() {
        override fun getCount() = shown.size
        override fun getItem(p: Int): Any = shown[p]
        override fun getItemId(p: Int) = p.toLong()
        override fun getView(p: Int, cv: View?, parent: ViewGroup?): View {
            val v = cv ?: makeTile()
            val t = v.tag as Tile
            val c = shown[p]
            t.title.text = (if (isVFav(c)) "★ " else "") + c.name
            t.img.load(if (c.logo.isEmpty()) null else c.logo)
            return v
        }
    }

    private inner class ChAdapter : BaseAdapter() {
        override fun notifyDataSetChanged() {
            super.notifyDataSetChanged()
            posterAdapter.notifyDataSetChanged()
        }
        override fun getCount() = shown.size
        override fun getItem(p: Int): Any = shown[p]
        override fun getItemId(p: Int) = p.toLong()
        override fun getView(p: Int, cv: View?, parent: ViewGroup?): View {
            val v = cv ?: makeRow()
            val r = v.tag as Row
            val c = shown[p]
            if (vodMenu) {
                r.title.text = c.name
                r.sub.visibility = View.GONE
                r.star.text = if (isVFav(c)) "★" else ""
                if (vodView == 0) {
                    r.logo.visibility = View.GONE
                } else {
                    r.logo.visibility = View.VISIBLE
                    r.logo.layoutParams = LinearLayout.LayoutParams(dp(52), dp(76))
                }
            } else {
                r.logo.visibility = View.VISIBLE
                r.logo.layoutParams = LinearLayout.LayoutParams(dp(44), dp(44))
                r.sub.visibility = View.VISIBLE
                r.title.text = (if (isLocked(c)) "🔒 " else "") + c.no + ". " + c.name
                r.sub.text = Epg.now(c.tvgId)?.title ?: c.group
                r.star.text = if (favs.contains(c.url)) "★" else ""
            }
            r.logo.load(if (c.logo.isEmpty()) null else c.logo)
            return v
        }
    }

    private fun buildUi() {
        val mp = ViewGroup.LayoutParams.MATCH_PARENT
        val wc = ViewGroup.LayoutParams.WRAP_CONTENT
        val root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }

        playerView = PlayerView(this).apply { useController = false }
        root.addView(playerView, FrameLayout.LayoutParams(mp, mp))

        val tap = View(this).apply { setOnClickListener { onTap() } }
        root.addView(tap, FrameLayout.LayoutParams(mp, mp))

        osdBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.END
            setBackgroundColor(0x99000000.toInt()); setPadding(dp(16), dp(10), dp(16), dp(10)); visibility = View.GONE
        }
        osdLogo = ImageView(this).apply { scaleType = ImageView.ScaleType.FIT_END; visibility = View.GONE }
        osd = TextView(this).apply { textSize = 22f; setTextColor(Color.WHITE); gravity = Gravity.END }
        osdBox.addView(osdLogo, LinearLayout.LayoutParams(dp(150), dp(70)))
        osdBox.addView(osd, LinearLayout.LayoutParams(wc, wc))
        root.addView(osdBox, FrameLayout.LayoutParams(wc, wc).apply {
            gravity = Gravity.TOP or Gravity.END; setMargins(0, dp(24), dp(24), 0)
        })

        status = TextView(this).apply {
            textSize = 24f; setTextColor(Color.WHITE); gravity = Gravity.CENTER
            setBackgroundColor(0xAA000000.toInt()); setPadding(dp(24), dp(16), dp(24), dp(16)); visibility = View.GONE
        }
        root.addView(status, FrameLayout.LayoutParams(wc, wc).apply { gravity = Gravity.CENTER })

        controls = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
            setBackgroundColor(0xAA000000.toInt()); setPadding(dp(8), dp(10), dp(8), dp(10)); visibility = View.GONE
        }
        btnRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
        seekRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), 0, dp(12), dp(6)); visibility = View.GONE
        }
        seekBar = SeekBar(this).apply { max = 1; keyProgressIncrement = 10 }
        seekTime = TextView(this).apply { textSize = 14f; setTextColor(Color.WHITE); setPadding(dp(10), 0, 0, 0) }
        seekBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser && vodMode) { player.seekTo(progress * 1000L); keepControls() }
            }
            override fun onStartTrackingTouch(s: SeekBar?) {}
            override fun onStopTrackingTouch(s: SeekBar?) {}
        })
        seekRow.addView(seekBar, LinearLayout.LayoutParams(0, wc, 1f))
        seekRow.addView(seekTime, LinearLayout.LayoutParams(wc, wc))
        btnPlay = btn("⏸") { if (player.isPlaying) player.pause() else player.play() }
        btnFav = btn("☆") { all.getOrNull(current)?.let { toggleFav(it) } }
        btnRow.addView(btn("☰ Izbornik") { showMenu() })
        btnRow.addView(btn("⏮") { if (vodMode) seekBy(-10000) else play(current - 1, -1) })
        btnRow.addView(btnPlay)
        btnRow.addView(btn("⏭") { if (vodMode) seekBy(10000) else play(current + 1, 1) })
        btnRow.addView(btnFav)
        btnRow.addView(btn("⛶ Format") { cycleResize() })
        controls.addView(seekRow, LinearLayout.LayoutParams(mp, wc))
        controls.addView(btnRow, LinearLayout.LayoutParams(mp, wc))
        root.addView(controls, FrameLayout.LayoutParams(mp, wc).apply { gravity = Gravity.BOTTOM })

        menuPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setBackgroundColor(0xF0101018.toInt())
            setPadding(dp(8), dp(8), dp(8), dp(6)); visibility = View.GONE
        }
        plSpinner = Spinner(this).apply { visibility = View.GONE }
        plSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) {
                if (pos != loadedIdx && pos < plists.size) {
                    plIdx = pos
                    prefs.edit().putInt("pl", pos).apply()
                    loadPlaylist(pos)
                }
            }
            override fun onNothingSelected(p: AdapterView<*>?) {}
        }
        groupSpinner = Spinner(this)
        groupSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) { toTop = true; if (vodMenu) onVodCategory(pos) else applyFilter() }
            override fun onNothingSelected(p: AdapterView<*>?) {}
        }
        search = EditText(this).apply {
            hint = "Traži kanal…"; setSingleLine(); setTextColor(Color.WHITE); setHintTextColor(Color.GRAY)
        }
        search.addTextChangedListener(object : TextWatcher {
            override fun afterTextChanged(s: Editable?) { if (vodMenu) applyVodFilter() else applyFilter() }
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
        })
        list = ListView(this)
        list.adapter = adapter
        list.setOnItemClickListener { _, _, pos, _ ->
            if (vodMenu) shown.getOrNull(pos)?.let { openVod(it) }
            else { shown.getOrNull(pos)?.let { play(it.no - 1) }; hideMenu() }
        }
        list.setOnItemLongClickListener { _, _, pos, _ ->
            shown.getOrNull(pos)?.let { if (vodMenu) toggleVFav(it) else toggleFav(it) }
            true
        }
        modeRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; visibility = View.GONE }
        btnMov = sbtn("🎬 Filmovi") { setVodMenu(true) }
        btnSer = sbtn("📚 Serije") { setVodMenu(true, true) }
        for (b in listOf(sbtn("📺 TV") { setVodMenu(false) }, btnMov, btnSer)) modeRow.addView(b)
        menuPanel.addView(modeRow, LinearLayout.LayoutParams(mp, wc))
        viewRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; visibility = View.GONE }
        val names = arrayOf("Popis", "Mini", "Posteri")
        for (i in 0 until 3) {
            val b = sbtn(names[i]) { setVodView(i) }
            viewBtns.add(b)
            viewRow.addView(b)
        }
        val toolRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        search.visibility = View.GONE
        btnSearch = sbtn("🔍 Traži") { askSearch() }
        toolRow.addView(viewRow)
        toolRow.addView(btnSearch)
        menuPanel.addView(toolRow, LinearLayout.LayoutParams(mp, wc))
        menuPanel.addView(plSpinner, LinearLayout.LayoutParams(mp, dp(40)))
        menuPanel.addView(groupSpinner, LinearLayout.LayoutParams(mp, dp(40)))
        menuPanel.addView(search, LinearLayout.LayoutParams(mp, wc))
        grid = GridView(this).apply {
            numColumns = GridView.AUTO_FIT; columnWidth = posterW + dp(14); stretchMode = GridView.STRETCH_COLUMN_WIDTH
            gravity = Gravity.CENTER_HORIZONTAL; verticalSpacing = dp(4); visibility = View.GONE
            selector = ColorDrawable(Color.TRANSPARENT)
        }
        grid.adapter = posterAdapter
        grid.setOnItemClickListener { _, _, pos, _ ->
            shown.getOrNull(pos)?.let { openVod(it) }
        }
        grid.setOnItemLongClickListener { _, _, pos, _ ->
            shown.getOrNull(pos)?.let { toggleVFav(it) }
            true
        }
        menuPanel.addView(list, LinearLayout.LayoutParams(mp, 0, 1f))
        menuPanel.addView(grid, LinearLayout.LayoutParams(mp, 0, 1f))
        menuPanel.addView(sbtn("MojTV " + appVer + " · provjeri ažuriranje") { checkUpdate(true) }.apply { textSize = 11f; alpha = 0.75f })
        root.addView(menuPanel, FrameLayout.LayoutParams(dp(460), mp).apply { gravity = Gravity.START })

        epgBox = ListView(this).apply {
            setBackgroundColor(0xE6101218.toInt()); visibility = View.GONE
            selector = ColorDrawable(0x883366FF.toInt())
        }
        epgBox.setOnItemClickListener { _, _, pos, _ -> epgItems.getOrNull(pos)?.let { showProg(it) } }
        root.addView(epgBox, FrameLayout.LayoutParams(dp(360), mp).apply { gravity = Gravity.END })
        list.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) { showEpg(pos) }
            override fun onNothingSelected(p: AdapterView<*>?) { if (!epgBox.hasFocus()) epgBox.visibility = View.GONE }
        }
        list.setOnFocusChangeListener { _, has ->
            if (has) showEpg(list.selectedItemPosition)
            else list.post { if (!list.hasFocus() && !epgBox.hasFocus()) epgBox.visibility = View.GONE }
        }

        setContentView(root)
    }

    private fun setStatus(t: String?) {
        if (t == null) status.visibility = View.GONE else { status.text = t; status.visibility = View.VISIBLE }
    }

    private fun fmt(t: Long) = tf.format(Date(t))

    private fun updateOsd() {
        if (vodMode) return
        val c = all.getOrNull(current) ?: return
        val sb = StringBuilder()
        if (c.logo.isNotEmpty()) {
            osdLogo.visibility = View.VISIBLE
            osdLogo.load(c.logo) {
                listener(onError = { _, _ ->
                    osdLogo.visibility = View.GONE
                    osd.text = if (osd.text.isEmpty()) c.name else c.name + "\n" + osd.text
                    osd.visibility = View.VISIBLE
                })
            }
        } else {
            osdLogo.visibility = View.GONE
            sb.append(c.name)
        }
        val now = Epg.now(c.tvgId)
        if (now != null) {
            if (sb.isNotEmpty()) sb.append("\n")
            sb.append(fmt(now.start)).append("  ").append(now.title)
            val nx = Epg.next(c.tvgId)
            if (nx != null) sb.append("\n› ").append(fmt(nx.start)).append("  ").append(nx.title)
        }
        osd.text = sb.toString()
        osd.visibility = if (sb.isEmpty()) View.GONE else View.VISIBLE
    }

    private fun showOsd() {
        if (vodMode) { flash(vodItem?.name ?: "", 4000); return }
        updateOsd(); osdBox.visibility = View.VISIBLE
        h.removeCallbacks(hideOsd); h.postDelayed(hideOsd, 5000)
    }

    private fun flash(msg: String, ms: Long = 2500) {
        osdLogo.visibility = View.GONE
        osd.text = msg; osd.visibility = View.VISIBLE; osdBox.visibility = View.VISIBLE
        h.removeCallbacks(hideOsd); h.postDelayed(hideOsd, ms)
    }

    private fun keepControls() { h.removeCallbacks(hideControls); h.postDelayed(hideControls, 6000) }

    private fun toggleControls() {
        if (controls.visibility == View.VISIBLE) controls.visibility = View.GONE
        else { controls.visibility = View.VISIBLE; keepControls(); btnRow.getChildAt(2).requestFocus() }
    }

    private fun showMenu() {
        controls.visibility = View.GONE; menuPanel.visibility = View.VISIBLE
        adapter.notifyDataSetChanged()
        if (firstMenu) { firstMenu = false; list.setSelection(0); grid.setSelection(0) }
        else {
            val pos = shown.indexOfFirst { it.no - 1 == current }
            if (pos >= 0) list.setSelection(pos)
        }
        if (vodMenu && vodView == 2) grid.requestFocus() else list.requestFocus()
    }

    private fun hideMenu() { menuPanel.visibility = View.GONE; epgBox.visibility = View.GONE }

    private fun goTop() {
        if (!toTop || shown.isEmpty()) return
        toTop = false
        list.post {
            list.setSelection(0); grid.setSelection(0)
            if (menuPanel.visibility == View.VISIBLE) {
                if (vodMenu && vodView == 2) grid.requestFocus() else list.requestFocus()
                if (list.hasFocus()) showEpg(0)
            }
        }
    }

    /** Raspored desno od izbornika (samo TV kanali i ako ima mjesta na ekranu). */
    private fun showEpg(pos: Int) {
        epgBox.visibility = View.GONE
        if (vodMenu || menuPanel.visibility != View.VISIBLE) return
        val c = shown.getOrNull(pos) ?: return
        val free = resources.displayMetrics.widthPixels - dp(460)
        if (free < dp(220) || c.tvgId.isEmpty() || isLocked(c)) return
        val t = System.currentTimeMillis()
        val l = (Epg.data[c.tvgId] ?: return).filter { it.stop > t }
        if (l.isEmpty()) return
        epgItems = l
        val rows = l.map { fmt(it.start) + "  " + it.title }
        epgBox.adapter = object : ArrayAdapter<String>(this, android.R.layout.simple_list_item_1, rows) {
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View =
                super.getView(position, convertView, parent).also { (it as TextView).setTextColor(Color.WHITE); it.textSize = 15f }
        }
        epgBox.layoutParams = FrameLayout.LayoutParams(minOf(free, dp(400)), ViewGroup.LayoutParams.MATCH_PARENT)
            .apply { gravity = Gravity.END }
        epgBox.visibility = View.VISIBLE
    }

    private fun showProg(p: Epg.Prog) {
        AlertDialog.Builder(this)
            .setTitle(p.title)
            .setMessage(fmt(p.start) + " – " + fmt(p.stop) + "\n\n" + p.desc.ifEmpty { "Opis nije dostupan." })
            .setPositiveButton("Natrag", null)
            .show()
    }

    // ---------------- Favoriti filmova i serija (spremljeno samo u aplikaciji) ----------------
    private fun vKey(c: Channel) = (if (c.url.isEmpty()) "s|" else "m|") + c.src + "|" + c.tvgId

    private fun vFavs(): JSONObject = try { JSONObject(prefs.getString("vfav", "{}") ?: "{}") } catch (e: Exception) { JSONObject() }

    private fun isVFav(c: Channel) = vFavs().has(vKey(c))

    private fun vFavList(): List<Channel> {
        val j = vFavs()
        val out = ArrayList<Channel>()
        for (k in j.keys()) {
            if (k.startsWith("s|") != serMode) continue
            val o = j.getJSONObject(k)
            out.add(Channel(0, o.optString("n"), o.optString("g"), o.optString("u"), o.optString("l"), o.optString("i"), emptyList(), false, o.optString("p")))
        }
        return visibleVod(out).sortedBy { it.name.lowercase() }
    }

    private fun toggleVFav(c: Channel) {
        val j = vFavs()
        val k = vKey(c)
        if (j.has(k)) { j.remove(k); flash("Uklonjeno iz favorita") }
        else {
            j.put(k, JSONObject().put("n", c.name).put("g", c.group).put("u", c.url).put("l", c.logo).put("i", c.tvgId).put("p", c.src))
            flash("Dodano u favorite ★")
        }
        prefs.edit().putString("vfav", j.toString()).apply()
        if (vodMenu && groupSpinner.selectedItemPosition == 1) { vodItems = vFavList(); applyVodFilter() }
        else adapter.notifyDataSetChanged()
    }

    private fun favButton(dlg: AlertDialog, c: Channel) {
        val b = dlg.getButton(AlertDialog.BUTTON_NEUTRAL)
        fun label() { b.text = if (isVFav(c)) "★ Ukloni iz favorita" else "☆ U favorite" }
        label()
        b.setOnClickListener { toggleVFav(c); label() }
    }

    private fun cycleResize() {
        resizeIdx = (resizeIdx + 1) % resizeModes.size
        playerView.resizeMode = resizeModes[resizeIdx]
        flash("Format: " + resizeNames[resizeIdx])
    }

    private fun onTap() {
        if (menuPanel.visibility == View.VISIBLE) hideMenu()
        else if (errorState || all.isEmpty() && !blocked) { errorState = false; load() }
        else if (gaveUp && !blocked) play(current)
        else if (!blocked) toggleControls()
    }

    // ---------------- Mreža ----------------
    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    private fun get(u: String): Pair<Int, String> {
        var url = u
        for (i in 0..5) {
            val c = URL(url).openConnection() as HttpURLConnection
            c.connectTimeout = 10000
            c.readTimeout = 30000
            c.instanceFollowRedirects = false
            c.setRequestProperty("User-Agent", if (userAgent.isEmpty()) "MojTV/2.0" else userAgent)
            val code = c.responseCode
            if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                val loc = c.getHeaderField("Location") ?: break
                url = URL(URL(url), loc).toString()
                c.disconnect()
                continue
            }
            val stream = if (code in 200..299) c.inputStream else c.errorStream
            val body = stream?.bufferedReader()?.use { it.readText() } ?: ""
            return Pair(code, body)
        }
        throw IOException("Previše preusmjeravanja")
    }

    private fun http(u: String): String {
        val r = get(u)
        if (r.first !in 200..299) throw IOException("HTTP " + r.first + " – " + shortUrl(u))
        return r.second
    }

    private fun shortUrl(u: String): String {
        return try {
            val x = URL(u)
            val s = x.host + (if (x.port > 0) ":" + x.port else "") + x.path
            if (s.length > 70) s.substring(0, 70) + "…" else s
        } catch (e: Exception) {
            u.take(70)
        }
    }

    private fun reportFail(c: Channel) {
        if (!reportedFails.add(c.name)) return
        Thread {
            try {
                get(Config.SERVER_URL + "api.php?a=fail&device=" + enc(deviceId()) + "&n=" + enc(c.name) + "&g=" + enc(c.group))
            } catch (e: Throwable) {
            }
        }.start()
    }

    private fun hostOf(u: String): String = try { URL(u).host } catch (e: Exception) { "?" }

    private fun errText(e: Throwable): String {
        val m = e.message
        return if (e is IOException && m != null && m.startsWith("HTTP")) m
        else e.javaClass.simpleName + (if (m != null) ": " + m else "")
    }

    private fun deviceId(): String =
        Settings.Secure.getString(contentResolver, Settings.Secure.ANDROID_ID) ?: "unknown"

    private fun beatUrl(): String = initUrl().replace("a=init", "a=beat")

    private var updateEnabled = true
    private var updateChecked = false

    @Suppress("DEPRECATION")
    private val appCode: Int by lazy {
        try {
            val pi = packageManager.getPackageInfo(packageName, 0)
            if (Build.VERSION.SDK_INT >= 28) pi.longVersionCode.toInt() else pi.versionCode
        } catch (e: Exception) { 0 }
    }

    /** Provjerava ima li na GitHubu novija verzija (izdanje "build-N") i nudi ažuriranje. */
    private fun checkUpdate(manual: Boolean) {
        if (!manual && (!updateEnabled || updateChecked)) return
        updateChecked = true
        Thread {
            try {
                val r = get("https://api.github.com/repos/" + Config.GITHUB_REPO + "/releases/latest")
                if (r.first != 200) throw IOException("HTTP " + r.first)
                val j = JSONObject(r.second)
                val no = Regex("[0-9]+").find(j.optString("tag_name"))?.value?.toIntOrNull() ?: 0
                val assets = j.optJSONArray("assets")
                var url = ""
                if (assets != null) for (i in 0 until assets.length()) {
                    val a = assets.optJSONObject(i) ?: continue
                    if (js(a, "name").endsWith(".apk")) { url = js(a, "browser_download_url"); break }
                }
                ui {
                    if (no > appCode && url.isNotEmpty()) askUpdate(no, url)
                    else if (manual) flash("Imaš najnoviju verziju (build " + appCode + ")", 3000)
                }
            } catch (e: Exception) {
                if (manual) ui { flash("Provjera ažuriranja nije uspjela: " + errText(e), 5000) }
            }
        }.start()
    }

    private fun askUpdate(no: Int, url: String) {
        AlertDialog.Builder(this)
            .setTitle("Dostupno ažuriranje")
            .setMessage("Nova verzija: build " + no + "\nTrenutna: build " + appCode + "\n\nPreuzeti i instalirati?")
            .setPositiveButton("Ažuriraj") { _, _ -> downloadAndInstall(url) }
            .setNegativeButton("Kasnije", null)
            .show()
    }

    private fun downloadAndInstall(url: String) {
        if (Build.VERSION.SDK_INT >= 26 && !packageManager.canRequestPackageInstalls()) {
            flash("Dopusti instalaciju iz ove aplikacije, pa ponovno odaberi Ažuriraj", 8000)
            try {
                startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + packageName)))
            } catch (e: Exception) {
            }
            return
        }
        flash("Preuzimanje ažuriranja…", 60000)
        Thread {
            try {
                val dir = File(cacheDir, "update")
                dir.mkdirs()
                val f = File(dir, "MojTV.apk")
                if (f.exists()) f.delete()
                downloadFile(url, f)
                ui { installApk(f) }
            } catch (e: Exception) {
                ui { flash("Preuzimanje nije uspjelo: " + errText(e), 6000) }
            }
        }.start()
    }

    private fun downloadFile(u: String, f: File) {
        var url = u
        for (i in 0..6) {
            val c = URL(url).openConnection() as HttpURLConnection
            c.connectTimeout = 15000
            c.readTimeout = 60000
            c.instanceFollowRedirects = false
            c.setRequestProperty("User-Agent", "MojTV")
            val code = c.responseCode
            if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                val loc = c.getHeaderField("Location") ?: break
                url = URL(URL(url), loc).toString()
                c.disconnect()
                continue
            }
            if (code !in 200..299) throw IOException("HTTP " + code)
            val total = c.contentLength
            var done = 0L
            var last = 0
            c.inputStream.use { ins ->
                f.outputStream().use { out ->
                    val buf = ByteArray(65536)
                    while (true) {
                        val n = ins.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        done += n
                        if (total > 0) {
                            val pc = (done * 100 / total).toInt()
                            if (pc >= last + 10) { last = pc; ui { flash("Preuzimanje " + pc + "%", 60000) } }
                        }
                    }
                }
            }
            return
        }
        throw IOException("Previše preusmjeravanja")
    }

    private fun installApk(f: File) {
        try {
            val uri = if (Build.VERSION.SDK_INT >= 24) FileProvider.getUriForFile(this, packageName + ".fileprovider", f) else Uri.fromFile(f)
            val i = Intent(Intent.ACTION_VIEW)
            i.setDataAndType(uri, "application/vnd.android.package-archive")
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            startActivity(i)
        } catch (e: Exception) {
            flash("Instalacija nije uspjela: " + errText(e), 6000)
        }
    }

    private val appVer: String by lazy {
        try { packageManager.getPackageInfo(packageName, 0).versionName ?: "" } catch (e: Exception) { "" }
    }

    private fun initUrl(): String {
        val nm = Build.MANUFACTURER + " " + Build.MODEL
        return Config.SERVER_URL + "api.php?a=init&device=" + enc(deviceId()) + "&name=" + enc(nm) + "&v=" + enc(appVer)
    }

    // ---------------- Podaci ----------------
    private fun showBlocked(body: String) {
        val st = try { JSONObject(body).optString("status") } catch (e: Exception) { "" }
        val t = if (st == "pending") "Uređaj čeka odobrenje" else "Uređaj je blokiran"
        setStatus(t + "\nID: " + deviceId())
    }

    private fun applySettings(j: JSONObject) {
        pin = j.optString("pin")
        userAgent = j.optString("ua")
        epgUrl = j.optString("epg")
        val arr = j.optJSONArray("locked")
        val l = ArrayList<String>()
        if (arr != null) for (k in 0 until arr.length()) l.add(arr.getString(k).lowercase())
        locked = l
    }

    private fun load() {
        errorState = false
        setStatus("Povezivanje…")
        Thread {
            try {
                val r = get(initUrl())
                if (r.first == 403) {
                    ui { blocked = true; player.stop(); showBlocked(r.second) }
                    return@Thread
                }
                if (r.first != 200) throw IOException("HTTP " + r.first + " – server: " + shortUrl(Config.SERVER_URL + "api.php"))
                val j = JSONObject(r.second)
                ui { blocked = false; applySettings(j); applyRules(j); setupPlaylists(j); checkUpdate(false) }
            } catch (e: Exception) {
                ui { errorState = true; setStatus("Greška (server): " + errText(e) + "\nDodirni za ponovni pokušaj") }
            }
        }.start()
    }

    private fun onBeat(code: Int, body: String) {
        if (code == 403) {
            if (!blocked) {
                blocked = true
                h.removeCallbacks(retry)
                player.stop()
                showBlocked(body)
            }
        } else if (code == 200) {
            if (blocked) { blocked = false; load(); return }
            try {
                val j = JSONObject(body)
                applySettings(j)
                val ver = j.optString("ver")
                if (ver.isNotEmpty() && ver != rulesVer && !reloading) refreshRules()
            } catch (e: Exception) {}
            adapter.notifyDataSetChanged()
        }
    }

    private fun strList(a: JSONArray?): List<String> {
        val l = ArrayList<String>()
        if (a != null) for (k in 0 until a.length()) l.add(a.getString(k))
        return l
    }

    private fun applyRules(j: JSONObject) {
        mergeMode = j.optBoolean("merge", true)
        dedupeMode = j.optInt("dedupe", 1)
        vodEnabled = j.optBoolean("vod", true)
        seriesEnabled = j.optBoolean("series", true)
        updateEnabled = j.optBoolean("update", true)
        updateModeRow()
        rulesVer = j.optString("ver")
        serverCat = j.optString("cat")
        val r = j.optJSONObject("rules") ?: return
        hiddenGroups = strList(r.optJSONArray("hide_groups")).toSet()
        hiddenCh = strList(r.optJSONArray("hide_ch")).toSet()
        order = strList(r.optJSONArray("order"))
        val am = HashMap<String, String>()
        val aa = r.optJSONArray("alias")
        if (aa != null) for (k in 0 until aa.length()) {
            val o = aa.getJSONObject(k)
            am[o.getString("f")] = o.getString("t")
        }
        alias = am
        val mvs = r.optJSONArray("move")
        val mm = HashMap<String, ArrayList<String>>()
        if (mvs != null) for (k in 0 until mvs.length()) {
            val o = mvs.getJSONObject(k)
            mm.getOrPut(o.getString("n")) { ArrayList() }.add(o.getString("g"))
        }
        moveMap = mm
        val xs = HashSet<String>()
        val xa = r.optJSONArray("excl")
        if (xa != null) for (k in 0 until xa.length()) {
            val o = xa.getJSONObject(k)
            xs.add(o.getString("g") + "\u0001" + o.getString("n"))
        }
        exclSet = xs
    }

    private fun refreshRules() {
        reloading = true
        Thread {
            var j: JSONObject? = null
            try {
                val r = get(initUrl())
                if (r.first == 200) j = JSONObject(r.second)
            } catch (e: Exception) {
            }
            val res = j
            ui {
                reloading = false
                if (res != null) {
                    val oldMerge = mergeMode
                    applySettings(res)
                    applyRules(res)
                    if (oldMerge != mergeMode) load() else compose(false)
                }
            }
        }.start()
    }

    private fun setupPlaylists(j: JSONObject) {
        val arr = j.getJSONArray("playlists")
        val l = ArrayList<PlRef>()
        for (k in 0 until arr.length()) {
            val o = arr.getJSONObject(k)
            l.add(PlRef(o.optString("id"), o.getString("name"), o.optString("url"), o.optString("type", "m3u"), o.optString("server"), o.optString("user"), o.optString("pass")))
        }
        plists = l
        cache.clear()
        vodCats = listOf(); serCats = listOf(); vodCache.clear()
        updateModeRow()
        loadedIdx = -1
        if (l.isEmpty()) { setStatus("Nema playlisti.\nDodaj ih u panelu."); return }
        if (mergeMode) { plSpinner.visibility = View.GONE; loadMerged(); return }
        plIdx = prefs.getInt("pl", 0).coerceIn(0, l.size - 1)
        plSpinner.visibility = if (l.size > 1) View.VISIBLE else View.GONE
        plSpinner.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, l.map { it.name })
        plSpinner.setSelection(plIdx)
        loadPlaylist(plIdx)
    }

    private fun loadMerged() {
        loadedIdx = -2
        setStatus("Učitavanje lista…")
        val lists = plists
        Thread {
            val raws = ArrayList<List<Channel>>()
            var epg = ""
            var err = ""
            for (i in lists.indices) {
                try {
                    val p = cache[i] ?: fetchPl(lists[i]).also { cache[i] = it }
                    raws.add(p.channels)
                    if (epg.isEmpty()) epg = p.epg
                } catch (e: Exception) {
                    err += (if (err.isEmpty()) "" else "\n") + lists[i].name + ": " + errText(e)
                }
            }
            ui {
                if (raws.isEmpty()) {
                    loadedIdx = -1; errorState = true
                    setStatus("Greška: " + err + "\nDodirni za ponovni pokušaj")
                } else {
                    rawLists = raws; epgFromList = epg; compose(true)
                    if (err.isNotEmpty()) flash("Nisu učitane liste:\n" + err, 10000)
                }
            }
        }.start()
    }

    private fun js(o: JSONObject, k: String): String = if (o.isNull(k)) "" else o.optString(k)

    private fun fetchPl(p: PlRef): Parsed = if (p.type == "xtream") fetchXtream(p) else fetchList(p.url, p.id)

    /** Xtream Codes: prave kategorije, logotipi i EPG ID-ovi izravno od pružatelja (samo TV uživo). */
    private fun fetchXtream(p: PlRef): Parsed {
        val base = p.server.trimEnd('/')
        val q = "username=" + enc(p.user) + "&password=" + enc(p.pass)
        val bad = "Xtream: neispravan odgovor (provjeri server, korisnika i lozinku)"
        val cats = HashMap<String, String>()
        val ca = try { JSONArray(http("$base/player_api.php?$q&action=get_live_categories")) } catch (e: org.json.JSONException) { throw IOException(bad) }
        for (i in 0 until ca.length()) {
            val o = ca.optJSONObject(i) ?: continue
            cats[js(o, "category_id")] = js(o, "category_name").trim()
        }
        val sa = try { JSONArray(http("$base/player_api.php?$q&action=get_live_streams")) } catch (e: org.json.JSONException) { throw IOException(bad) }
        val out = ArrayList<Channel>()
        val u = Uri.encode(p.user)
        val pw = Uri.encode(p.pass)
        for (i in 0 until sa.length()) {
            val o = sa.optJSONObject(i) ?: continue
            val sid = js(o, "stream_id")
            val name = js(o, "name").trim()
            if (sid.isEmpty() || name.isEmpty()) continue
            val grp = (cats[js(o, "category_id")] ?: "").ifEmpty { "Ostalo" }
            val ts = "$base/live/$u/$pw/$sid"
            out.add(Channel(0, name, grp, ts + ".ts", js(o, "stream_icon"), js(o, "epg_channel_id"), listOf(ts + ".m3u8"), false, p.id))
        }
        if (out.isEmpty()) throw IOException("Xtream: nema kanala (provjeri pretplatu)")
        return Parsed(out, "$base/xmltv.php?$q")
    }

    private fun fetchList(u: String, id: String): Parsed {
        val body = http(u)
        val p = M3U.parse(body)
        if (p.channels.isEmpty()) throw IOException("prazan odgovor: " + body.take(60).replace('\n', ' '))
        return Parsed(p.channels.map { it.copy(src = id) }, p.epg)
    }

    private fun loadPlaylist(i: Int, tried: Int = 0) {
        loadedIdx = i
        val cached = cache[i]
        if (cached != null) { rawLists = listOf(cached.channels); epgFromList = cached.epg; compose(true); return }
        setStatus("Učitavanje liste…")
        Thread {
            try {
                val p = fetchPl(plists[i])
                ui { cache[i] = p; rawLists = listOf(p.channels); epgFromList = p.epg; compose(true) }
            } catch (e: Exception) {
                ui {
                    if (tried + 1 < plists.size) {
                        val nx = (i + 1) % plists.size
                        flash("Lista " + plists[i].name + " ne radi:\n" + errText(e) + "\nProbavam: " + plists[nx].name, 6000)
                        loadPlaylist(nx, tried + 1)
                        plSpinner.setSelection(nx)
                    } else {
                        loadedIdx = -1; errorState = true
                        setStatus("Greška: " + errText(e) + "\nDodirni za ponovni pokušaj")
                    }
                }
            }
        }.start()
    }

    /** Pravila iz panela: sakrij grupe/kanale, preimenuj grupe, spoji duplikate, poredaj grupe. */
    private fun build(): List<Channel> {
        val orig = ArrayList<Channel>()
        val copies = ArrayList<Channel>()
        for (pl in rawLists) for (c in pl) {
            if (hiddenCh.contains(c.name)) continue
            if (!hiddenGroups.contains(c.group) && !exclSet.contains(c.group + "\u0001" + c.name)) orig.add(c)
            val tg = moveMap[c.name]
            if (tg != null) for (t in tg) if (!hiddenGroups.contains(t)) copies.add(c.copy(group = t, dup = true))
        }
        val grp3 = mergeMode && dedupeMode == 3
        val origA: List<Channel> = if (grp3) orig.map { c ->
            val a = alias[c.group]
            if (a != null && a.isNotEmpty()) c.copy(group = a) else c
        } else orig
        var res: List<Channel> = if (mergeMode && dedupeMode > 0) Merge.dedupe(origA, dedupeMode == 2, grp3) else orig
        var cps: List<Channel> = copies
        if (mergeMode && dedupeMode > 0) {
            val byG = LinkedHashMap<String, ArrayList<Channel>>()
            for (c in copies) byG.getOrPut(c.group) { ArrayList() }.add(c)
            val outc = ArrayList<Channel>()
            for (v in byG.values) outc.addAll(Merge.dedupe(v, dedupeMode == 2))
            cps = outc
        }
        if (!grp3) {
            res = res.map { c ->
                val a = alias[c.group]
                if (a != null && a.isNotEmpty()) c.copy(group = a) else c
            }
        }
        res = res + cps
        // "HR", "hr " i "Hr" postaju jedna grupa
        val canon = HashMap<String, String>()
        res = res.map { c ->
            val g = canon.getOrPut(c.group.trim().lowercase()) { c.group.trim() }
            if (g != c.group) c.copy(group = g) else c
        }
        res = res.distinctBy { it.group.lowercase() + "\u0001" + it.url }
        val names = LinkedHashSet<String>()
        for (c in res) names.add(c.group)
        val ord = ArrayList<String>()
        for (g in order) {
            val a = (alias[g] ?: g).trim().lowercase()
            val n = names.firstOrNull { it.lowercase() == a }
            if (n != null && !ord.contains(n)) ord.add(n)
        }
        for (g in names) if (!ord.contains(g)) ord.add(g)
        val idx = HashMap<String, Int>()
        ord.forEachIndexed { i, g -> idx[g] = i }
        res = res.sortedBy { idx[it.group] ?: 0 }
        return res.mapIndexed { i, c -> c.copy(no = i + 1) }
    }

    private fun compose(autoPlay: Boolean) {
        val curUrl = all.getOrNull(current)?.url
        all = build()
        if (all.isEmpty()) {
            shown = listOf(); adapter.notifyDataSetChanged(); current = -1
            setStatus("Nema kanala za prikaz."); return
        }
        groups = all.map { it.group }.distinct()
        if (!vodMenu) { fillGroupSpinner(); applyFilter() }
        loadEpg(epgFromList)
        uploadCatalog()
        if (autoPlay) {
            setStatus(null)
            val last = prefs.getString("last", null)
            val idx = all.indexOfFirst { it.url == last }
            play(if (idx >= 0) idx else 0, 1)
        } else {
            if (!blocked) setStatus(null)
            current = all.indexOfFirst { it.url == curUrl }
            updateFavBtn()
            if (current < 0) play(0, 1)
        }
    }

    private fun uploadCatalog() {
        val src = rawLists.flatten()
        if (src.isEmpty()) return
        val sb = StringBuilder()
        for (c in src) sb.append(c.group).append('\u0001').append(c.name).append('\u0001').append(c.src).append('\n')
        val hash = sb.toString().hashCode().toString()
        if (hash == serverCat) return
        Thread {
            try {
                val arr = JSONArray()
                for (c in src) {
                    val e = JSONArray()
                    e.put(c.group)
                    e.put(c.name)
                    e.put(c.src)
                    arr.put(e)
                }
                val url = Config.SERVER_URL + "api.php?a=catalog&device=" + enc(deviceId()) + "&hash=" + hash
                if (post(url, arr.toString()) == 200) serverCat = hash
            } catch (e: Throwable) {
            }
        }.start()
    }

    private fun post(u: String, body: String): Int {
        val c = URL(u).openConnection() as HttpURLConnection
        c.requestMethod = "POST"
        c.doOutput = true
        c.connectTimeout = 10000
        c.readTimeout = 30000
        c.setRequestProperty("Content-Type", "application/json; charset=utf-8")
        c.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
        val code = c.responseCode
        c.disconnect()
        return code
    }

    private fun loadEpg(epg: String) {
        val url = if (epgUrl.isNotEmpty()) epgUrl else epg
        if (url.isEmpty()) return
        val ids = HashSet<String>()
        for (c in all) if (c.tvgId.isNotEmpty()) ids.add(c.tvgId)
        if (ids.isEmpty()) return
        Thread {
            try {
                Epg.load(url, ids)
                ui { adapter.notifyDataSetChanged(); if (osdBox.visibility == View.VISIBLE) updateOsd() }
            } catch (e: Throwable) {
            }
        }.start()
    }

    private fun fillGroupSpinner() {
        val items = ArrayList<String>()
        items.add("Sve grupe")
        items.add("★ Favoriti")
        for (g in groups) items.add(if (groupLocked(g)) "🔒 $g" else g)
        groupSpinner.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, items)
    }

    // ---------------- Filmovi (Xtream VOD) ----------------
    private fun updateModeRow() {
        val hasX = plists.any { it.type == "xtream" }
        val has = hasX && (vodEnabled || seriesEnabled)
        btnMov.visibility = if (vodEnabled) View.VISIBLE else View.GONE
        btnSer.visibility = if (seriesEnabled) View.VISIBLE else View.GONE
        modeRow.visibility = if (has) View.VISIBLE else View.GONE
        if (vodMenu && (!has || (serMode && !seriesEnabled) || (!serMode && !vodEnabled))) setVodMenu(false)
    }

    private fun cats(): List<VodCat> = if (serMode) serCats else vodCats

    private fun openVod(c: Channel) { if (serMode) showSeriesDetail(c) else showVodDetail(c) }

    private fun setVodMenu(on: Boolean, series: Boolean = false) {
        vodMenu = on
        serMode = on && series
        search.setText("")
        updateSearchBtn()
        search.hint = if (on) (if (serMode) "Traži seriju…" else "Traži film…") else "Traži kanal…"
        if (on) {
            plSpinner.visibility = View.GONE
            vodItems = listOf(); shown = listOf()
            if (cats().isEmpty()) loadVodCats() else fillVodSpinner()
        } else {
            plSpinner.visibility = if (plists.size > 1 && !mergeMode) View.VISIBLE else View.GONE
            fillGroupSpinner(); applyFilter()
        }
        applyVodView()
    }

    private fun setVodView(v: Int) {
        vodView = v
        prefs.edit().putInt("vodview2", v).apply()
        applyVodView()
    }

    private fun applyVodView() {
        val posters = vodMenu && vodView == 2
        grid.visibility = if (posters) View.VISIBLE else View.GONE
        list.visibility = if (posters) View.GONE else View.VISIBLE
        viewRow.visibility = if (vodMenu) View.VISIBLE else View.GONE
        for (i in viewBtns.indices) viewBtns[i].alpha = if (i == vodView) 1f else 0.55f
        val w = if (posters) (resources.displayMetrics.widthPixels * 0.92).toInt() else dp(460)
        menuPanel.layoutParams = FrameLayout.LayoutParams(w, ViewGroup.LayoutParams.MATCH_PARENT).apply { gravity = Gravity.START }
        adapter.notifyDataSetChanged()
        if (menuPanel.visibility == View.VISIBLE) { if (posters) grid.requestFocus() else list.requestFocus() }
    }

    private fun fillVodSpinner() {
        val cl = cats()
        val multi = cl.map { it.pl.id }.distinct().size > 1
        val items = ArrayList<String>()
        items.add(if (serMode) "Sve serije" else "Svi filmovi")
        items.add("★ Favoriti")
        for (c in cl) items.add((if (groupLocked(c.name)) "🔒 " else "") + c.name + (if (multi) " (" + c.pl.name + ")" else ""))
        groupSpinner.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, items)
    }

    private fun loadVodCats() {
        flash("Učitavanje kategorija…", 3000)
        val ser = serMode
        val xs = plists.filter { it.type == "xtream" }
        Thread {
            val out = ArrayList<VodCat>()
            var err = ""
            for (p in xs) {
                try {
                    val base = p.server.trimEnd('/')
                    val q = "username=" + enc(p.user) + "&password=" + enc(p.pass)
                    val ca = JSONArray(http("$base/player_api.php?$q&action=" + (if (ser) "get_series_categories" else "get_vod_categories")))
                    for (i in 0 until ca.length()) {
                        val o = ca.optJSONObject(i) ?: continue
                        val id = js(o, "category_id")
                        if (id.isEmpty()) continue
                        out.add(VodCat(p, id, js(o, "category_name").trim().ifEmpty { "Ostalo" }))
                    }
                } catch (e: Exception) {
                    err = errText(e)
                }
            }
            ui {
                if (ser) serCats = out else vodCats = out
                if (out.isEmpty()) flash("Nema kategorija" + (if (err.isNotEmpty()) "\n" + err else ""), 5000)
                if (vodMenu) { fillVodSpinner(); adapter.notifyDataSetChanged() }
            }
        }.start()
    }

    private fun vodItemsFrom(sa: JSONArray, ser: Boolean, p: PlRef, groupOf: (JSONObject) -> String): List<Channel> {
        val base = p.server.trimEnd('/')
        val u = Uri.encode(p.user)
        val pw = Uri.encode(p.pass)
        val out = ArrayList<Channel>()
        for (i in 0 until sa.length()) {
            val o = sa.optJSONObject(i) ?: continue
            val name = js(o, "name").trim()
            if (name.isEmpty()) continue
            val grp = groupOf(o)
            if (ser) {
                val sid = js(o, "series_id")
                if (sid.isEmpty()) continue
                out.add(Channel(0, name, grp, "", js(o, "cover").ifEmpty { js(o, "stream_icon") }, sid, emptyList(), false, p.id))
            } else {
                val sid = js(o, "stream_id")
                if (sid.isEmpty()) continue
                val ext = js(o, "container_extension").ifEmpty { "mp4" }
                out.add(Channel(0, name, grp, "$base/movie/$u/$pw/$sid.$ext", js(o, "stream_icon"), sid, emptyList(), false, p.id))
            }
        }
        return out
    }

    private fun onVodCategory(pos: Int) {
        val cl = cats()
        if (pos <= 0) { loadVodAll(); return }
        if (pos == 1) { vodItems = vFavList(); applyVodFilter(); return }
        if (pos > cl.size + 1) { vodItems = listOf(); shown = listOf(); adapter.notifyDataSetChanged(); return }
        val vc = cl[pos - 2]
        if (groupLocked(vc.name) && !unlocked) { askPin { onVodCategory(pos) }; return }
        val ser = serMode
        val key = (if (ser) "s:" else "m:") + vc.pl.id + ":" + vc.id
        val cached = vodCache[key]
        if (cached != null) { vodItems = cached; applyVodFilter(); return }
        flash(if (ser) "Učitavanje serija…" else "Učitavanje filmova…", 3000)
        Thread {
            try {
                val base = vc.pl.server.trimEnd('/')
                val q = "username=" + enc(vc.pl.user) + "&password=" + enc(vc.pl.pass)
                val sa = JSONArray(http("$base/player_api.php?$q&action=" + (if (ser) "get_series" else "get_vod_streams") + "&category_id=" + enc(vc.id)))
                val out = vodItemsFrom(sa, ser, vc.pl) { vc.name }
                ui {
                    vodCache[key] = out
                    if (serMode == ser) { vodItems = out; applyVodFilter() }
                    if (out.isEmpty()) flash("Kategorija je prazna", 3000)
                }
            } catch (e: Exception) {
                ui { flash("Greška: " + errText(e), 6000) }
            }
        }.start()
    }

    private fun visibleVod(l: List<Channel>): List<Channel> =
        if (!unlocked && pin.isNotEmpty()) l.filter { !groupLocked(it.group) } else l

    /** "Svi filmovi" / "Sve serije": jedan popis iz svih kategorija (kategorije koje traže PIN se izostavljaju dok se ne otključaju). */
    private fun loadVodAll() {
        val ser = serMode
        val key = if (ser) "s:all" else "m:all"
        val cached = vodCache[key]
        if (cached != null) { vodItems = visibleVod(cached); applyVodFilter(); return }
        flash(if (ser) "Učitavanje svih serija…" else "Učitavanje svih filmova…", 4000)
        val xs = plists.filter { it.type == "xtream" }
        val cl = cats()
        Thread {
            val out = ArrayList<Channel>()
            var err = ""
            for (p in xs) {
                try {
                    val base = p.server.trimEnd('/')
                    val q = "username=" + enc(p.user) + "&password=" + enc(p.pass)
                    val names = HashMap<String, String>()
                    for (c in cl) if (c.pl.id == p.id) names[c.id] = c.name
                    val sa = JSONArray(http("$base/player_api.php?$q&action=" + (if (ser) "get_series" else "get_vod_streams")))
                    out.addAll(vodItemsFrom(sa, ser, p) { o -> names[js(o, "category_id")] ?: "" })
                } catch (e: Exception) {
                    err = errText(e)
                }
            }
            ui {
                vodCache[key] = out
                if (serMode == ser && vodMenu) { vodItems = visibleVod(out); applyVodFilter() }
                if (out.isEmpty()) flash("Nema sadržaja" + (if (err.isNotEmpty()) "\n" + err else ""), 5000)
            }
        }.start()
    }

    private fun applyVodFilter() {
        val q = search.text.toString().trim().lowercase()
        shown = if (q.isEmpty()) vodItems else vodItems.filter { it.name.lowercase().contains(q) }
        adapter.notifyDataSetChanged()
        goTop()
    }

    private fun updateSearchBtn() {
        val q = search.text.toString().trim()
        btnSearch.text = if (q.isEmpty()) "🔍 Traži" else "🔍 \"" + q + "\"  (promijeni)"
    }

    private fun askSearch() {
        val et = EditText(this)
        et.setSingleLine()
        et.setText(search.text.toString())
        et.setSelection(et.text.length)
        et.hint = if (vodMenu) "Naziv filma" else "Naziv kanala"
        val dlg = AlertDialog.Builder(this)
            .setTitle("Traži")
            .setView(et)
            .setPositiveButton("Traži") { _, _ -> search.setText(et.text.toString().trim()); updateSearchBtn() }
            .setNeutralButton("Očisti") { _, _ -> search.setText(""); updateSearchBtn() }
            .setNegativeButton("Odustani", null)
            .create()
        dlg.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
        dlg.show()
        et.requestFocus()
        et.setOnEditorActionListener { _, _, _ ->
            dlg.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
            true
        }
    }

    /** Detalji filma: plakat, opis i gumb Pokreni (opis dolazi od pružatelja, ako ga ima). */
    private fun showVodDetail(c: Channel) {
        val pl = plists.firstOrNull { it.id == c.src }
        val dm = resources.displayMetrics
        val tall = dm.heightPixels > dm.widthPixels
        val hdp = (dm.heightPixels / dm.density).toInt()
        val textH = dp(maxOf(160, if (tall) hdp - 420 else hdp - 160))
        val mp = ViewGroup.LayoutParams.MATCH_PARENT
        val root = LinearLayout(this).apply {
            orientation = if (tall) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
            setPadding(dp(16), dp(12), dp(16), dp(4))
        }
        val img = ImageView(this).apply { scaleType = if (tall) ImageView.ScaleType.FIT_CENTER else ImageView.ScaleType.FIT_START }
        root.addView(img, if (tall) LinearLayout.LayoutParams(mp, dp(200))
            else LinearLayout.LayoutParams(dp(180), minOf(dp(270), textH)))
        val tv = TextView(this).apply {
            textSize = if (tall) 16f else 17f; setTextColor(Color.WHITE)
            setPadding(if (tall) 0 else dp(16), if (tall) dp(10) else 0, 0, 0)
            text = "Učitavanje opisa…"
        }
        val sv = ScrollView(this)
        sv.addView(tv)
        root.addView(sv, if (tall) LinearLayout.LayoutParams(mp, textH)
            else LinearLayout.LayoutParams(0, textH, 1f))
        if (c.logo.isNotEmpty()) img.load(c.logo)
        val dlg = AlertDialog.Builder(this)
            .setTitle(c.name)
            .setView(root)
            .setPositiveButton("▶ Pokreni") { _, _ -> playVod(c) }
            .setNegativeButton("Natrag", null)
            .setNeutralButton("☆ U favorite", null)
            .create()
        dlg.show()
        favButton(dlg, c)
        dlg.window?.setLayout((dm.widthPixels * 0.94).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT)
        if (pl == null || c.tvgId.isEmpty()) { tv.text = "Opis nije dostupan."; return }
        Thread {
            var txt = "Opis nije dostupan."
            try {
                val base = pl.server.trimEnd('/')
                val q = "username=" + enc(pl.user) + "&password=" + enc(pl.pass)
                val j = JSONObject(http("$base/player_api.php?$q&action=get_vod_info&vod_id=" + enc(c.tvgId)))
                val info = j.optJSONObject("info")
                if (info != null) {
                    val year = js(info, "releasedate").ifEmpty { js(info, "releaseDate") }.ifEmpty { js(info, "year") }
                    val rating = js(info, "rating")
                    val meta = listOf(year, js(info, "genre"), if (rating.isNotEmpty() && rating != "0") "★ " + rating else "", js(info, "duration"))
                        .filter { it.isNotEmpty() }
                    val sb = StringBuilder()
                    if (meta.isNotEmpty()) sb.append(meta.joinToString(" · ")).append("\n\n")
                    val plot = js(info, "plot").ifEmpty { js(info, "description") }
                    sb.append(if (plot.isNotEmpty()) plot else "Opis nije dostupan.")
                    val dir = js(info, "director")
                    val cast = js(info, "cast")
                    if (dir.isNotEmpty()) sb.append("\n\nRežija: ").append(dir)
                    if (cast.isNotEmpty()) sb.append("\n\nGlumci: ").append(cast)
                    txt = sb.toString()
                }
            } catch (e: Exception) {
            }
            ui { if (dlg.isShowing) tv.text = txt }
        }.start()
    }

    /** Serija: opis, odabir sezone i popis epizoda (Xtream get_series_info). */
    private fun showSeriesDetail(c: Channel) {
        val pl = plists.firstOrNull { it.id == c.src } ?: return
        val mp = ViewGroup.LayoutParams.MATCH_PARENT
        val wc = ViewGroup.LayoutParams.WRAP_CONTENT
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(10), dp(16), dp(4))
        }
        val top = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val img = ImageView(this).apply { scaleType = ImageView.ScaleType.FIT_START }
        top.addView(img, LinearLayout.LayoutParams(dp(100), dp(150)))
        val tv = TextView(this).apply {
            textSize = 13f; setTextColor(Color.WHITE); setPadding(dp(12), 0, 0, 0)
            text = "Učitavanje…"
        }
        val sv = ScrollView(this)
        sv.addView(tv)
        top.addView(sv, LinearLayout.LayoutParams(0, dp(150), 1f))
        root.addView(top, LinearLayout.LayoutParams(mp, wc))
        val seasonSpin = Spinner(this)
        root.addView(seasonSpin, LinearLayout.LayoutParams(mp, wc))
        val epList = ListView(this)
        root.addView(epList, LinearLayout.LayoutParams(mp, dp(180)))
        if (c.logo.isNotEmpty()) img.load(c.logo)
        val dlg = AlertDialog.Builder(this)
            .setTitle(c.name)
            .setView(root)
            .setNegativeButton("Zatvori", null)
            .setNeutralButton("☆ U favorite", null)
            .create()
        dlg.show()
        favButton(dlg, c)
        dlg.window?.setLayout((resources.displayMetrics.widthPixels * 0.94).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT)
        val seasons = ArrayList<Pair<Int, List<Ep>>>()
        epList.setOnItemClickListener { _, _, pos, _ ->
            val ep = seasons.getOrNull(seasonSpin.selectedItemPosition)?.second?.getOrNull(pos)
            if (ep != null) {
                dlg.dismiss()
                playVod(Channel(0, c.name + " – " + ep.title, c.group, ep.url, c.logo, "", emptyList(), false, c.src))
            }
        }
        seasonSpin.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) {
                val eps = seasons.getOrNull(pos)?.second ?: return
                epList.adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_list_item_1, eps.map { it.title })
            }
            override fun onNothingSelected(p: AdapterView<*>?) {}
        }
        Thread {
            var txt = "Opis nije dostupan."
            var err = ""
            val found = ArrayList<Pair<Int, List<Ep>>>()
            try {
                val base = pl.server.trimEnd('/')
                val q = "username=" + enc(pl.user) + "&password=" + enc(pl.pass)
                val j = JSONObject(http("$base/player_api.php?$q&action=get_series_info&series_id=" + enc(c.tvgId)))
                val info = j.optJSONObject("info")
                if (info != null) {
                    val year = js(info, "releaseDate").ifEmpty { js(info, "releasedate") }.ifEmpty { js(info, "year") }
                    val rating = js(info, "rating")
                    val meta = listOf(year, js(info, "genre"), if (rating.isNotEmpty() && rating != "0") "★ " + rating else "")
                        .filter { it.isNotEmpty() }
                    val sb = StringBuilder()
                    if (meta.isNotEmpty()) sb.append(meta.joinToString(" · ")).append("\n\n")
                    val plot = js(info, "plot").ifEmpty { js(info, "description") }
                    sb.append(if (plot.isNotEmpty()) plot else "Opis nije dostupan.")
                    val dir = js(info, "director")
                    val cast = js(info, "cast")
                    if (dir.isNotEmpty()) sb.append("\n\nRežija: ").append(dir)
                    if (cast.isNotEmpty()) sb.append("\n\nGlumci: ").append(cast)
                    txt = sb.toString()
                }
                val u = Uri.encode(pl.user)
                val pw = Uri.encode(pl.pass)
                val bySeason = java.util.TreeMap<Int, ArrayList<Ep>>()
                fun addEp(o: JSONObject, hint: Int) {
                    val id = js(o, "id")
                    if (id.isEmpty()) return
                    val sn = js(o, "season").toIntOrNull() ?: hint
                    val num = js(o, "episode_num").toIntOrNull() ?: 0
                    val ext = js(o, "container_extension").ifEmpty { "mp4" }
                    val t = js(o, "title").ifEmpty { "Epizoda " + num }
                    bySeason.getOrPut(sn) { ArrayList() }.add(Ep("S" + sn + "E" + num + "  " + t, "$base/series/$u/$pw/$id.$ext", sn, num))
                }
                val eps = j.opt("episodes")
                if (eps is JSONObject) {
                    val keys = eps.keys()
                    while (keys.hasNext()) {
                        val k = keys.next()
                        val arr = eps.optJSONArray(k) ?: continue
                        for (i in 0 until arr.length()) {
                            val o = arr.optJSONObject(i) ?: continue
                            addEp(o, k.toIntOrNull() ?: 0)
                        }
                    }
                } else if (eps is JSONArray) {
                    for (i in 0 until eps.length()) {
                        val e0 = eps.opt(i)
                        if (e0 is JSONArray) {
                            for (x in 0 until e0.length()) {
                                val o = e0.optJSONObject(x) ?: continue
                                addEp(o, i + 1)
                            }
                        } else if (e0 is JSONObject) {
                            addEp(e0, 0)
                        }
                    }
                }
                for ((sn, l) in bySeason) {
                    l.sortBy { it.num }
                    found.add(Pair(sn, l))
                }
            } catch (e: Exception) {
                err = errText(e)
            }
            ui {
                if (dlg.isShowing) {
                    tv.text = txt + (if (found.isEmpty()) "\n\n" + (if (err.isNotEmpty()) err else "Nema epizoda.") else "")
                    seasons.clear()
                    seasons.addAll(found)
                    if (found.isNotEmpty()) {
                        seasonSpin.adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, found.map { "Sezona " + it.first })
                    }
                }
            }
        }.start()
    }

    private fun playVod(c: Channel) {
        hideMenu()
        h.removeCallbacks(retry)
        failRounds = 0; gaveUp = false
        vodMode = true; vodItem = c
        seekRow.visibility = View.VISIBLE
        btnFav.visibility = View.GONE
        player.setMediaItem(MediaItem.fromUri(c.url))
        player.prepare()
        player.playWhenReady = true
        flash(c.name, 4000)
    }

    private fun exitVod() {
        if (!vodMode) return
        vodMode = false; vodItem = null
        seekRow.visibility = View.GONE
        btnFav.visibility = View.VISIBLE
    }

    private fun fmtTime(ms: Long): String {
        val s = ms / 1000
        val hh = s / 3600
        val mm = (s % 3600) / 60
        val ss = s % 60
        return if (hh > 0) String.format(Locale.US, "%d:%02d:%02d", hh, mm, ss) else String.format(Locale.US, "%02d:%02d", mm, ss)
    }

    private fun seekBy(ms: Long) {
        val d = player.duration
        var t = player.currentPosition + ms
        if (t < 0) t = 0
        if (d > 0 && t > d - 1000) t = d - 1000
        player.seekTo(t)
        flash(fmtTime(t) + (if (d > 0) " / " + fmtTime(d) else ""), 1500)
    }

    private val vodTick = object : Runnable {
        override fun run() {
            if (vodMode) {
                val d = player.duration
                if (d > 0) {
                    seekBar.max = (d / 1000).toInt()
                    if (!seekBar.isPressed) seekBar.progress = (player.currentPosition / 1000).toInt()
                    seekTime.text = fmtTime(player.currentPosition) + " / " + fmtTime(d)
                }
            }
            h.postDelayed(this, 1000)
        }
    }

    private fun applyFilter() {
        val g = groupSpinner.selectedItemPosition
        val q = search.text.toString().trim().lowercase()
        shown = all.filter { c ->
            val okGroup = when {
                g <= 0 -> true
                g == 1 -> favs.contains(c.url)
                else -> c.group == groups.getOrNull(g - 2)
            }
            okGroup && (q.isEmpty() || c.name.lowercase().contains(q))
        }
        adapter.notifyDataSetChanged()
        goTop()
    }

    // ---------------- Favoriti / zaključavanje ----------------
    private fun toggleFav(c: Channel) {
        if (!favs.remove(c.url)) favs.add(c.url)
        prefs.edit().putStringSet("fav", HashSet<String>(favs)).apply()
        applyFilter()
        updateFavBtn()
        if (osdBox.visibility == View.VISIBLE) updateOsd()
    }

    private fun updateFavBtn() {
        val c = all.getOrNull(current)
        btnFav.text = if (c != null && favs.contains(c.url)) "★" else "☆"
    }

    private fun groupLocked(g: String): Boolean {
        if (pin.isEmpty()) return false
        val lg = g.lowercase()
        return locked.any { lg.contains(it) }
    }

    private fun isLocked(c: Channel) = !unlocked && groupLocked(c.group)

    private fun askPin(onOk: () -> Unit) {
        val et = EditText(this)
        et.inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
        et.hint = "PIN"
        AlertDialog.Builder(this)
            .setTitle("Zaključani sadržaj")
            .setView(et)
            .setPositiveButton("OK") { _, _ ->
                if (et.text.toString() == pin) { unlocked = true; onOk() } else flash("Pogrešan PIN")
            }
            .setNegativeButton("Odustani", null)
            .show()
    }

    // ---------------- Reprodukcija ----------------
    private fun play(i: Int, step: Int = 0) {
        if (all.isEmpty() || blocked) return
        exitVod()
        var idx = i.mod(all.size)
        if (step != 0) {
            var n = 0
            while ((isLocked(all[idx]) || all[idx].dup) && n < all.size) { idx = (idx + step).mod(all.size); n++ }
        }
        if (isLocked(all[idx])) { val t = idx; askPin { play(t) }; return }
        h.removeCallbacks(retry)
        current = idx
        triedHls = false
        srcIdx = 0
        failRounds = 0
        gaveUp = false
        val c = all[idx]
        startUrl(c.url, false)
        prefs.edit().putString("last", c.url).apply()
        updateFavBtn()
        showOsd()
    }

    private fun startUrl(url: String, hls: Boolean) {
        val item = if (hls) MediaItem.Builder().setUri(url).setMimeType("application/x-mpegURL").build()
                   else MediaItem.fromUri(url)
        player.setMediaItem(item); player.prepare(); player.playWhenReady = true
    }

    // ---------------- Tipke (daljinski) ----------------
    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        if (e.action == KeyEvent.ACTION_DOWN && controls.visibility == View.VISIBLE) keepControls()
        if (e.action == KeyEvent.ACTION_DOWN && menuPanel.visibility == View.VISIBLE && menuJump(e.keyCode)) return true
        return super.dispatchKeyEvent(e)
    }

    /** Izbornik: lijevo = skok na gornji dio, CH+/CH- = stranica gore/dolje. */
    private fun menuJump(k: Int): Boolean {
        if (epgBox.hasFocus()) {
            if (k != KeyEvent.KEYCODE_DPAD_LEFT && k != KeyEvent.KEYCODE_BACK) return false
            list.requestFocus(); list.setSelection(epgFrom)
            return true
        }
        if (k == KeyEvent.KEYCODE_DPAD_RIGHT && list.hasFocus() && epgBox.visibility == View.VISIBLE) {
            epgFrom = list.selectedItemPosition
            epgBox.requestFocus(); epgBox.setSelection(0)
            return true
        }
        val inGrid = grid.hasFocus()
        if (!inGrid && !list.hasFocus()) return false
        val view: AbsListView = if (inGrid) grid else list
        val pos = view.selectedItemPosition
        val cols = if (inGrid) maxOf(1, grid.numColumns) else 1
        val page = if (inGrid) cols * 3 else 10
        when (k) {
            KeyEvent.KEYCODE_DPAD_LEFT -> {
                if (pos >= 0 && pos % cols != 0) return false
                val top = if (modeRow.visibility == View.VISIBLE) modeRow.getChildAt(0) else groupSpinner
                return top.requestFocus()
            }
            KeyEvent.KEYCODE_CHANNEL_UP, KeyEvent.KEYCODE_PAGE_UP -> view.setSelection(maxOf(0, pos - page))
            KeyEvent.KEYCODE_CHANNEL_DOWN, KeyEvent.KEYCODE_PAGE_DOWN ->
                view.setSelection(maxOf(0, minOf(shown.size - 1, pos + page)))
            else -> return false
        }
        return true
    }

    override fun onKeyDown(k: Int, e: KeyEvent): Boolean {
        if (menuPanel.visibility == View.VISIBLE) {
            if (k == KeyEvent.KEYCODE_BACK || k == KeyEvent.KEYCODE_MENU) { hideMenu(); return true }
            if (k == KeyEvent.KEYCODE_PROG_YELLOW) {
                if (!vodMenu) shown.getOrNull(list.selectedItemPosition)?.let { toggleFav(it) }
                return true
            }
            return super.onKeyDown(k, e)
        }
        if (vodMode) {
            val bar = controls.visibility == View.VISIBLE
            when (k) {
                KeyEvent.KEYCODE_MEDIA_REWIND -> { seekBy(-10000); return true }
                KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> { seekBy(10000); return true }
                KeyEvent.KEYCODE_DPAD_LEFT -> if (!bar) { seekBy(-10000); return true }
                KeyEvent.KEYCODE_DPAD_RIGHT -> if (!bar) { seekBy(10000); return true }
                KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN -> if (!bar) {
                    controls.visibility = View.VISIBLE; keepControls()
                    btnRow.getChildAt(0).requestFocus()
                    return true
                }
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> if (!bar) {
                    if (player.isPlaying) player.pause() else player.play()
                    controls.visibility = View.VISIBLE; keepControls()
                    return true
                }
            }
        }
        when (k) {
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_CHANNEL_UP, KeyEvent.KEYCODE_MEDIA_NEXT -> { play(current + 1, 1); return true }
            KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_CHANNEL_DOWN, KeyEvent.KEYCODE_MEDIA_PREVIOUS -> { play(current - 1, -1); return true }
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> { onTap(); return true }
            KeyEvent.KEYCODE_MENU -> { if (!blocked && all.isNotEmpty()) showMenu(); return true }
            KeyEvent.KEYCODE_INFO -> { showOsd(); return true }
            KeyEvent.KEYCODE_PROG_YELLOW -> { all.getOrNull(current)?.let { toggleFav(it) }; return true }
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> { if (player.isPlaying) player.pause() else player.play(); return true }
            KeyEvent.KEYCODE_BACK -> if (controls.visibility == View.VISIBLE) { controls.visibility = View.GONE; return true }
        }
        return super.onKeyDown(k, e)
    }

    // ---------------- Životni ciklus / full screen ----------------
    @Suppress("DEPRECATION")
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) window.decorView.systemUiVisibility = (View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                or View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                or View.SYSTEM_UI_FLAG_LAYOUT_STABLE or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION)
    }
    override fun onStart() { super.onStart(); if (current >= 0 && !blocked) player.playWhenReady = true }
    override fun onStop() { super.onStop(); player.playWhenReady = false }
    override fun onDestroy() { super.onDestroy(); h.removeCallbacksAndMessages(null); player.release() }
}
