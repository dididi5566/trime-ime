package com.osfans.trime.screenshot

import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.ContextWrapper
import android.view.View
import android.widget.FrameLayout
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.captureRoboImage
import com.osfans.trime.TrimeApplication
import com.osfans.trime.core.CandidateProto
import com.osfans.trime.core.Candidates
import com.osfans.trime.core.CompositionProto
import com.osfans.trime.core.KeyModifiers
import com.osfans.trime.core.KeyValue
import com.osfans.trime.core.RimeApi
import com.osfans.trime.core.RimeMessage
import com.osfans.trime.core.RimeSchema
import com.osfans.trime.core.SchemaItem
import com.osfans.trime.core.StatusProto
import com.osfans.trime.core.data.DataManager
import com.osfans.trime.daemon.RimeDaemon
import com.osfans.trime.daemon.RimeSession
import com.osfans.trime.data.db.CollectionHelper
import com.osfans.trime.data.db.DatabaseBean
import com.osfans.trime.ime.bar.ui.ToolButton
import com.osfans.trime.ime.keyboard.KeyView
import com.osfans.trime.ime.popup.PopupDelegate
import com.osfans.trime.ime.symbol.LiquidWindow
import com.osfans.trime.ime.window.BoardWindowManager
import com.osfans.trime.ui.main.MainActivity
import com.osfans.trime.ui.main.MainViewModel
import com.osfans.trime.ui.setup.SetupActivity
import org.kodein.di.direct
import org.kodein.di.instance
import com.osfans.trime.data.prefs.AppPrefs
import com.osfans.trime.data.theme.ColorManager
import com.osfans.trime.data.theme.ThemeTestSupport
import com.osfans.trime.ime.core.InputView
import com.osfans.trime.ime.core.TrimeInputMethodService
import com.osfans.trime.util.KeyboardSelectPanel
import com.osfans.trime.util.MenuPanel
import com.osfans.trime.util.MyPage
import com.osfans.trime.data.db.ClipboardHelper
import com.osfans.trime.util.TranslateBar
import com.osfans.trime.util.VoiceInput
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.runBlocking
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.util.zip.ZipFile

/**
 * 无真机/无模拟器截图自查：Robolectric Native Graphics 真实绘制 View，Roborazzi 出 PNG。
 *
 * 规格对齐她的手机截图（921x2048，键盘区 y=1230 起，高 818px）：
 * 截图是 1080x2400 按 0.8528 缩放；密度取 440dpi（2.75），宽 1080/2.75=392.7dp。
 * 渲染直接用截图坐标系：宽 921px，density=921/392.7=2.345 px/dp，
 * fontScale=1.0（scaledDensity=density），键盘区高 818px。这样 PNG 与她的截图
 * 键盘区逐像素同尺寸，可直接重叠对照，差 0px。
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = Application::class, qualifiers = "zh-rCN-w393dp-h873dp-xxhdpi")
class KeyboardScreenshotTest {

    companion object {
        const val W = 921
        const val H = 818
        const val DENSITY = 921f / 392.7f // 2.345 px/dp，截图坐标系
        val OUT = File("/home/hatch/workspace/input-method/screenshots")
        var fakeComposing = false
    }

    private lateinit var app: Application
    private lateinit var activity: Activity
    private lateinit var service: FakeService
    private lateinit var inputView: InputView
    private lateinit var host: FrameLayout

    class FakeService : TrimeInputMethodService() {
        var inputViewRef: InputView? = null
        override fun attachOverlay(view: View, topOnly: Boolean, heightDp: Int?): Boolean {
            val iv = inputViewRef ?: return false
            iv.attachOverlay(view, topOnly, heightDp)
            return true
        }
        override fun attachVoiceOverlay(view: View): Boolean {
            val iv = inputViewRef ?: return false
            iv.attachVoiceOverlay(view)
            return true
        }
        override fun switchKeyboard(id: String) { inputViewRef?.switchKeyboard(id) }
        override fun showClipboard(tab: Int) { inputViewRef?.showClipboard(tab) }
    }

    // RimeSchema 构造会调 native，截图测试用 Unsafe 绕过构造
    private fun fakeSchema(): RimeSchema {
            val unsafeClass = Class.forName("sun.misc.Unsafe")
            val f = unsafeClass.getDeclaredField("theUnsafe").apply { isAccessible = true }
            val unsafe = f.get(null)
        val schema = unsafeClass.getMethod("allocateInstance", Class::class.java)
            .invoke(unsafe, RimeSchema::class.java) as RimeSchema
        RimeSchema::class.java.getDeclaredField("schemaId")
            .apply { isAccessible = true }.set(schema, "wanxiang")
        RimeSchema::class.java.getDeclaredField("alphabet")
            .apply { isAccessible = true }.set(schema, "abcdefghijklmnopqrstuvwxyz")
        RimeSchema::class.java.getDeclaredField("switches")
            .apply { isAccessible = true }.set(schema, emptyList<RimeSchema.Switch>())
        return schema
    }

    private inner class FakeApi : RimeApi {
        val options = mutableMapOf<String, Boolean>("simplification" to true)
        override val messageFlow: SharedFlow<RimeMessage<*>> = MutableSharedFlow()
        override val isReady = true
        override val schemaCached = fakeSchema()
        override val statusCached: StatusProto
            get() = StatusProto(isComposing = fakeComposing, isAsciiMode = options["ascii_mode"] ?: false)
        override val compositionCached = CompositionProto()
        override val hasMenu = false
        override val paging = false
        override suspend fun isEmpty() = true
        override suspend fun deploy() {}
        override suspend fun updateConfig() {}
        override suspend fun syncUserData() = true
        override suspend fun processKey(value: Int, modifiers: UInt, isVirtual: Boolean) = true
        override suspend fun processKey(value: KeyValue, modifiers: KeyModifiers, isVirtual: Boolean) = true
        override suspend fun simulateKeySequence(sequence: String) = true
        override suspend fun selectCandidate(idx: Int, global: Boolean) = true
        override suspend fun deleteCandidate(idx: Int, global: Boolean) = true
        override suspend fun changeCandidatePage(backward: Boolean) = true
        override suspend fun moveCursorPos(position: Int) {}
        override suspend fun availableSchemata() = arrayOf<SchemaItem>()
        override suspend fun enabledSchemata() = arrayOf<SchemaItem>()
        override suspend fun setEnabledSchemata(schemaIds: Array<String>) = true
        override suspend fun selectedSchemata() = arrayOf<SchemaItem>()
        override suspend fun selectedSchemaId() = "wanxiang"
        override suspend fun selectSchema(schemaId: String) = true
        override suspend fun currentSchema() = fakeSchema()
        override suspend fun commitComposition() = true
        override suspend fun clearComposition() {}
        override suspend fun getRawInput() = ""
        override suspend fun setRuntimeOption(option: String, value: Boolean) { options[option] = value }
        override suspend fun getRuntimeOption(option: String) = options[option] ?: false
        override suspend fun setNullInputType(value: Boolean) {}
        override suspend fun getCandidates(startIndex: Int, limit: Int): Array<CandidateProto> {
            val all = (1..60).map { CandidateProto("候选$it", "", "$it") }
            return all.drop(startIndex).take(limit).toTypedArray()
        }
        override suspend fun setCandidatePagingMode(enabled: Boolean) {}
    }

    private class FakeSession(private val api: RimeApi) : RimeSession {
        override fun <T> run(block: suspend RimeApi.() -> T): T = runBlocking { api.block() }
        override suspend fun <T> runOnReady(block: suspend RimeApi.() -> T): T = api.block()
        override fun runIfReady(block: suspend RimeApi.() -> Unit) { runBlocking { api.block() } }
        override val lifecycleScope: CoroutineScope = CoroutineScope(Dispatchers.Main)
    }

    private fun applyPhoneMetrics(ctx: Context) {
        val dm = ctx.resources.displayMetrics
        dm.density = DENSITY
        dm.scaledDensity = DENSITY // fontScale 1.0
        dm.densityDpi = (DENSITY * 160).toInt()
        dm.widthPixels = W
        dm.heightPixels = 2048
        val cfg = ctx.resources.configuration
        cfg.densityDpi = dm.densityDpi
        cfg.fontScale = 1.0f
        cfg.screenWidthDp = 393
        cfg.screenHeightDp = 873
    }

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        applyPhoneMetrics(app)

        // TrimeApplication 单例指向沙箱 Application（不跑它的 onCreate）
        val trimeApp = TrimeApplication()
        ContextWrapper::class.java.getDeclaredMethod("attachBaseContext", Context::class.java)
            .apply { isAccessible = true }
            .invoke(trimeApp, app)
        TrimeApplication::class.java.getDeclaredField("instance")
            .apply { isAccessible = true }
            .set(null, trimeApp)

        runCatching {
            val kt = Class.forName("splitties.init.AppCtxKt")
            kt.methods.first { it.name == "injectAsAppCtx" }.invoke(null, app)
        }
        AppPrefs.initDefault(app.getSharedPreferences("shot", Context.MODE_PRIVATE))
        // KeyAction 等通过 RimeDaemon 取会话，塞假会话进去
        val fakeSession = FakeSession(FakeApi())
        @Suppress("UNCHECKED_CAST")
        val sessions = RimeDaemon::class.java.getDeclaredField("sessions")
            .apply { isAccessible = true }.get(RimeDaemon) as MutableMap<String, RimeSession>
        sessions["main"] = fakeSession
        runCatching { CollectionHelper.init(app) }

        // 从 v22 包里种字体/图标/背景到 shared 目录（与真机部署后一致）
        seedAssetsFromApk()

        val theme = ThemeTestSupport.decodeThemeFile("../../repo/theme/trime-custom.trime.yaml")
        ColorManager.attachTheme(theme)
        ColorManager.init(app.resources.configuration)
        val scope = ColorManager.currentScope()!!

        service = FakeService()
        ContextWrapper::class.java.getDeclaredMethod("attachBaseContext", Context::class.java)
            .apply { isAccessible = true }
            .invoke(service, app)
        applyPhoneMetrics(service)

        TrimeInputMethodService::class.java.getDeclaredField("rime")
            .apply { isAccessible = true }.set(service, fakeSession)
        inputView = InputView(service, fakeSession, scope)
        service.inputViewRef = inputView

        activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        applyPhoneMetrics(activity)
        host = FrameLayout(activity)
        host.setBackgroundColor(0xFFEEEFF3.toInt())
        // 输入法窗口高度=内容高，顶部对齐；截图底部多出的是手势条区
        host.addView(
            inputView,
            FrameLayout.LayoutParams(W, android.view.ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                gravity = android.view.Gravity.TOP
            },
        )
        activity.setContentView(host, FrameLayout.LayoutParams(W, H))
        idle()
    }

    private fun seedAssetsFromApk() {
        val apk = File("../../trime-ime-v22.apk")
        if (!apk.isFile) return
        ZipFile(apk).use { zip ->
            val entries = zip.entries()
            while (entries.hasMoreElements()) {
                val e = entries.nextElement()
                if (e.isDirectory) continue
                val name = e.name
                val dest = when {
                    name.startsWith("assets/shared/fonts/") ->
                        File(DataManager.sharedDataDir, "fonts/" + name.substringAfterLast('/'))
                    name.startsWith("assets/shared/backgrounds/") ->
                        File(DataManager.sharedDataDir, "backgrounds/" + name.removePrefix("assets/shared/backgrounds/"))
                    else -> null
                } ?: continue
                dest.parentFile?.mkdirs()
                zip.getInputStream(e).use { input -> dest.outputStream().use { input.copyTo(it) } }
            }
        }
        // 仓库图标覆盖 APK 旧图标，改图标后截图立刻能看到
        File("../../repo/icons").listFiles { f -> f.name.endsWith(".png") }?.forEach { src ->
            val dest = File(DataManager.sharedDataDir, "backgrounds/icons/" + src.name)
            dest.parentFile?.mkdirs(); src.copyTo(dest, overwrite = true)
        }
    }

    private fun idle() {
        Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
    }

    private fun shot(name: String, height: Int = H) {
        idle()
        host.measure(
            View.MeasureSpec.makeMeasureSpec(W, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY),
        )
        host.layout(0, 0, W, height)
        idle()
        OUT.mkdirs()
        val f = File(OUT, "$name.png")
        host.captureRoboImage(f)
        println("SHOT $name ${f.length()}")
    }

    /** 常用语数据是异步分页加载，等它落定再截图（空状态要等加载完成才显示）。 */
    private fun waitAsync() {
        repeat(40) {
            idle()
            Thread.sleep(50)
        }
        idle()
    }

    private fun layoutHost(height: Int = H) {
        idle()
        host.measure(View.MeasureSpec.makeMeasureSpec(W, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
        host.layout(0, 0, W, height); idle()
    }
    private fun View.walk(): List<View> {
        val out = mutableListOf(this)
        if (this is android.view.ViewGroup) for (i in 0 until childCount) out += getChildAt(i).walk()
        return out
    }

    private fun switchToDark() {
        val scope = ColorManager.currentScope()!!
        val dark = scope.theme.presetColorSchemes["mi_dark"]!!
        // ColorScheme 是 Map 的 typealias，internal 方法名带模块后缀，按前缀找
        scope.javaClass.declaredMethods
            .first { it.name.startsWith("updateScheme") && it.parameterCount == 1 && it.parameterTypes[0].isAssignableFrom(dark.javaClass) }
            .apply { isAccessible = true }.invoke(scope, dark)
        // 真机切方案走 ColorManager 会 bump generation，Key 的颜色缓存靠它失效；
        // 测试里手动 bump，否则键面还停在浅色缓存。
        val genField = ColorManager.javaClass.getDeclaredField("generation")
            .apply { isAccessible = true }
        genField.setLong(ColorManager, genField.getLong(ColorManager) + 1)
        inputView.refreshColors()
        host.setBackgroundColor(0xFF1E1E22.toInt())
        idle()
    }

    @Test
    fun allStates() {
        shot("01-main")

        // 候选栏：打 ta 的候选
        inputView.handleMessageForTest(
            RimeMessage.CompositionMessage(CompositionProto(2, 2, 0, 2, "ta", "他")),
        )
        inputView.handleMessageForTest(
            RimeMessage.BulkCandidatesMessage(
                Candidates.Bulk(
                    total = 8, highlighted = 0,
                    candidates = arrayOf(
                        CandidateProto("他", "", "1"), CandidateProto("她", "", "2"),
                        CandidateProto("它", "", "3"), CandidateProto("𲰼", "", "4"),
                        CandidateProto("塔", "", "5"), CandidateProto("踏", "", "6"),
                        CandidateProto("塌", "", "7"), CandidateProto("榻", "", "8"),
                    ),
                ),
            ),
        )
        fakeComposing = true; fun inv(v: android.view.View){ v.invalidate(); if(v is android.view.ViewGroup) for(i in 0 until v.childCount) inv(v.getChildAt(i)) }; inv(inputView); shot("02-candidate"); fakeComposing = false // 候选容器固定高，与主键盘同高

        // 单个候选必须靠左一格，不能拉满整行居中（真机实测「你」在中间）
        inputView.handleMessageForTest(
            RimeMessage.BulkCandidatesMessage(
                Candidates.Bulk(total = 1, highlighted = 0, candidates = arrayOf(CandidateProto("你", "", "1"))),
            ),
        )
        fakeComposing = true; inv(inputView); shot("02b-candidate-single"); fakeComposing = false

        inputView.handleMessageForTest(RimeMessage.CompositionMessage(CompositionProto()))
        inputView.handleMessageForTest(RimeMessage.BulkCandidatesMessage(Candidates.Bulk(total=0, highlighted=0, candidates=arrayOf())))
        inputView.switchKeyboard("number")
        shot("03-number")

        inputView.switchKeyboard("sym_mi_common")
        shot("04-symbol")

        inputView.switchKeyboard("default")
        MenuPanel.toggle(service)
        shot("05-menu")
        MenuPanel.dismiss()

        KeyboardSelectPanel.toggle(service)
        shot("06-keyboard-select")
        KeyboardSelectPanel.dismiss()

        // 清掉组字，让第二行显示工具栏（照她截图：翻译条+工具栏两行都在）
        inputView.handleMessageForTest(RimeMessage.CompositionMessage(CompositionProto()))
        inputView.handleMessageForTest(
            RimeMessage.BulkCandidatesMessage(
                Candidates.Bulk(total = 0, highlighted = 0, candidates = arrayOf()),
            ),
        )
        TranslateBar.toggle(service)
        // 翻译条覆盖工具栏区，键盘总高不变（画布818）
        shot("07-translate", 949) // 翻译条+工具栏+四行键，面板长高
        TranslateBar.dismiss()

        inputView.showClipboard(1)
        waitAsync()
        shot("08-common-phrases", 874) // 页头加高24dp

        inputView.switchKeyboard("default")
        VoiceInput.showOverlay(service)
        shot("09-voice-silence")
        VoiceInput.bandLevels = FloatArray(57) { i -> (0.25f + 0.7f * kotlin.math.abs(kotlin.math.sin(i * 0.55f))) }
        // 声纹弹簧要几帧才长起来，等它落定再拍（只 idle 一帧拍到的是静音点线）
        repeat(20) { idle(); Thread.sleep(30) }
        shot("10-voice-speaking")
        VoiceInput.dismissForFinish()

        // v25 扩覆盖：英文/9键/符号子页/编辑键盘/菜单下半屏
        inputView.switchKeyboard("letter")
        waitAsync(); idle()
        shot("16-english")
        inputView.switchKeyboard("9jian")
        shot("17-t9")
        inputView.switchKeyboard("sym_mi_cn")
        shot("18-symbol-cn")
        inputView.switchKeyboard("sym_mi_en")
        shot("19-symbol-en")
        inputView.switchKeyboard("sym_mi_url")
        shot("20-symbol-url")
        inputView.switchKeyboard("edit")
        shot("21-edit")
        inputView.switchKeyboard("default")
        MenuPanel.toggle(service); layoutHost()
        val menuSv = host.walk().filterIsInstance<android.widget.ScrollView>().firstOrNull { it.isShown }
        if (menuSv != null) {
            // 滚到行界：不露半截残字，标签不与头像/颜拓重叠
            val grid = menuSv.getChildAt(0) as android.view.ViewGroup
            val rowH = grid.getChildAt(0).height
            menuSv.scrollTo(0, rowH * 2); idle()
        }
        shot("22-menu-full") // 真滚动到中段，与05/34合起来覆盖全部25项
        MenuPanel.dismiss()
        inputView.showClipboard(0)
        waitAsync()
        shot("23-clipboard", 874)


        // v26 补覆盖：表情各页/长按弹窗/候选展开/翻译有字/常用语有内容/菜单下半屏/设置页
        inputView.switchKeyboard("default")
        inputView.handleMessageForTest(RimeMessage.CompositionMessage(CompositionProto()))
        inputView.handleMessageForTest(RimeMessage.BulkCandidatesMessage(Candidates.Bulk(total=0, highlighted=0, candidates=arrayOf())))
        File(app.filesDir, "symbol_history").writeText("😂\n(≧▽≦)\n❤\n👍")
        val wm = inputView.di.direct.instance<BoardWindowManager>()
        val liquid = inputView.di.direct.instance<LiquidWindow>()
        wm.attachWindow(LiquidWindow)
        val liquidNames = listOf("history","emoji","hand","people","animal","food","travel","activity","object","symbol","ywz","cn","ascii","url","special","math","unit","pinyin","list")
        for (i in liquidNames.indices) { liquid.setDataByIndex(i); idle(); shot("27-liquid-" + liquidNames[i]) }
        inputView.switchKeyboard("default"); layoutHost()
        val popupKeys = host.walk().filterIsInstance<KeyView>().filter { it.hasPopup }
        if (popupKeys.isNotEmpty()) { popupKeys[0].performLongClick(); idle(); shot("28-popup-comma")
            inputView.di.direct.instance<PopupDelegate>().dismissAll() }
        if (popupKeys.size > 1) { layoutHost(); popupKeys[1].performLongClick(); idle(); shot("29-popup-period")
            inputView.di.direct.instance<PopupDelegate>().dismissAll() }
        // 候选展开
        inputView.handleMessageForTest(RimeMessage.CompositionMessage(CompositionProto(2,2,0,2,"ta","他")))
        inputView.handleMessageForTest(RimeMessage.BulkCandidatesMessage(Candidates.Bulk(total=60, highlighted=0,
            // 与02一致：真机词库ta顺序他她它𲰼塔踏塌榻，𲰼第4位
            candidates=listOf("他","她","它","𲰼","塔","踏","塌","榻","獭").mapIndexed { i, s -> CandidateProto(s,"","${i+1}") }.toTypedArray())))
        layoutHost(); waitAsync(); layoutHost()
        shot("30-candidate-many") // 单字候选填满一行到展开箭头
        val unroll = host.walk().firstOrNull { it.contentDescription == "展开候选" && it.visibility == View.VISIBLE }
        if (unroll != null) { runCatching { unroll.performClick(); waitAsync(); shot("31-candidates-unrolled")
            val rv = host.walk().filterIsInstance<androidx.recyclerview.widget.RecyclerView>().filter { it.isShown }.maxByOrNull { it.height }
            rv?.scrollBy(0, 100000); idle(); shot("42-candidates-unrolled-bottom") // 滚到底末行完整
        }.onFailure { println("UNROLL FAILED: $it"); it.printStackTrace() } }
        inputView.switchKeyboard("default")
        inputView.handleMessageForTest(RimeMessage.CompositionMessage(CompositionProto()))
        inputView.handleMessageForTest(RimeMessage.BulkCandidatesMessage(Candidates.Bulk(total=0, highlighted=0, candidates=arrayOf())))
        TranslateBar.toggle(service)
        TranslateBar.capture("这是一句很长的中文用来验证翻译输入框会显示尾巴和光标不会把后面截掉看不见")
        idle(); layoutHost(); idle()
        shot("32-translate-text", 949) // 长句尾部+光标，工具栏Q行都在
        TranslateBar.showResult(service, "This is a long sentence to verify the result row and its commit button")
        shot("41-translate-result", 1119) // 结果行占自己的行
        TranslateBar.dismiss()
        runBlocking {
            CollectionHelper.deleteAll(skipPinned = false)
            listOf("谢谢你的帮助","这是一条比较长的常用语，用来验证长文本会换行完整显示，不会被卡片截断，后面还有一句补上","稍后回复你","地址发我一下","好的，收到","路上注意安全").forEachIndexed { i, t ->
                CollectionHelper.insert(DatabaseBean(text=t, pinned=i==0, time=System.currentTimeMillis()-i*1000))
            }
        }
        inputView.showClipboard(1); waitAsync(); shot("33-common-phrases-data", 874)
        inputView.switchKeyboard("default")
        MenuPanel.toggle(service); layoutHost()
        val sv = host.walk().filterIsInstance<android.widget.ScrollView>().firstOrNull { it.isShown }
        if (sv != null) {
            val max = (sv.getChildAt(0).height - sv.height).coerceAtLeast(0)
            val grid = sv.getChildAt(0) as android.view.ViewGroup
            val rowH = grid.getChildAt(0).height
            sv.scrollTo(0, max); idle() // 滚到底：渐隐罩遮半截，意见反馈完整
        }
        shot("34-menu-bottom")
        MenuPanel.dismiss()
        // v27：我的（账号+输入统计+每日报告）/ 剪贴板双标签
        val statsPrefs = app.getSharedPreferences("input_stats", Context.MODE_PRIVATE)
        val fmt = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US)
        val cal = java.util.Calendar.getInstance()
        val ed = statsPrefs.edit().putLong("total", 128456L)
            .putString("first_day", "2024-06-01") // 示例数据自洽：两年多累计128456
        val seedCounts = listOf(326L, 512L, 289L, 640L, 198L, 455L, 720L)
        for (c in seedCounts) {
            ed.putLong("day_" + fmt.format(cal.time), c)
            cal.add(java.util.Calendar.DAY_OF_YEAR, -1)
        }
        ed.commit()
        MyPage.show(service); waitAsync(); shot("36-my-page")
        MyPage.dismiss()
        runCatching { ClipboardHelper.init(app) }
        runBlocking {
            runCatching {
                ClipboardHelper.deleteAll(skipUnpinned = false)
                listOf("明天上午十点开会", "https://example.com/abc", "地址：南昌市红谷滩区")
                    .forEachIndexed { i, t ->
                        ClipboardHelper.insert(DatabaseBean(text = t, time = System.currentTimeMillis() - i * 60000))
                    }
            }
        }
        inputView.showClipboard(0); waitAsync(); shot("37-clipboard-tabs", 874)
        inputView.switchKeyboard("default")
        // 深色模式：主键盘/菜单/翻译/常用语/符号面板都要是深色
        switchToDark()
        inputView.switchKeyboard("default")
        shot("11-dark-main")

        MenuPanel.toggle(service)
        shot("12-dark-menu")
        MenuPanel.dismiss()

        TranslateBar.toggle(service)
        shot("13-dark-translate", 949)
        TranslateBar.dismiss()

        inputView.showClipboard(1)
        waitAsync()
        shot("14-dark-common-phrases", 874)

        inputView.switchKeyboard("sym_mi_common")
        shot("15-dark-symbol")
        inputView.switchKeyboard("number")
        shot("24-dark-number")
        KeyboardSelectPanel.toggle(service)
        shot("25-dark-keyboard-select")
        KeyboardSelectPanel.dismiss()
        inputView.switchKeyboard("default")
        VoiceInput.showOverlay(service)
        shot("26-dark-voice")
        VoiceInput.bandLevels = FloatArray(57) { i -> (0.25f + 0.7f * kotlin.math.abs(kotlin.math.sin(i * 0.55f))) }
        repeat(20) { idle(); Thread.sleep(30) }
        shot("43-dark-voice-speaking") // 深色有声
        VoiceInput.dismissForFinish()
        layoutHost()
        val darkPopupKeys = host.walk().filterIsInstance<KeyView>().filter { it.hasPopup }
        if (darkPopupKeys.isNotEmpty()) { darkPopupKeys[0].performLongClick(); idle(); shot("38-dark-popup")
            inputView.di.direct.instance<PopupDelegate>().dismissAll() }
        MyPage.show(service); waitAsync(); shot("39-dark-my-page")
        MyPage.dismiss()
        // 深色候选展开
        inputView.handleMessageForTest(RimeMessage.CompositionMessage(CompositionProto(2,2,0,2,"ta","他")))
        inputView.handleMessageForTest(RimeMessage.BulkCandidatesMessage(Candidates.Bulk(total=60, highlighted=0,
            candidates=(1..8).map { CandidateProto("候选$it","","$it") }.toTypedArray())))
        layoutHost(); waitAsync(); layoutHost()
        val darkUnroll = host.walk().firstOrNull { it.contentDescription == "展开候选" && it.visibility == View.VISIBLE }
        if (darkUnroll != null) { runCatching { darkUnroll.performClick(); waitAsync(); shot("40-dark-candidates-unrolled") } }
        // 设置页
        runCatching {
            SetupActivity::class.java.getDeclaredField("shown").apply{isAccessible=true}.setBoolean(null,true)
            @Suppress("UNCHECKED_CAST")
            val sessions2 = RimeDaemon::class.java.getDeclaredField("sessions").apply{isAccessible=true}
                .get(RimeDaemon) as MutableMap<String, RimeSession>
            sessions2[MainViewModel::class.java.name] = FakeSession(FakeApi())
            Shadows.shadowOf(app).grantPermissions("android.permission.POST_NOTIFICATIONS")
            val act = Robolectric.buildActivity(MainActivity::class.java).setup().get()
            applyPhoneMetrics(act); idle()
            val decor = act.window.decorView
            decor.measure(View.MeasureSpec.makeMeasureSpec(W, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(2048, View.MeasureSpec.EXACTLY))
            decor.layout(0,0,W,2048); idle()
            decor.captureRoboImage(File(OUT, "35-settings.png"))
            println("SHOT 35-settings")
        }.onFailure { println("SETTINGS SHOT FAILED: $it"); it.printStackTrace() }

    }
}
