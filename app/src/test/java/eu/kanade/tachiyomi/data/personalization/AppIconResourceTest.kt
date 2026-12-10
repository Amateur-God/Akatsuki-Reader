package eu.kanade.tachiyomi.data.personalization

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.w3c.dom.Document
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

@Execution(ExecutionMode.CONCURRENT)
class AppIconResourceTest {

    @Test
    fun `every catalog icon has a matching manifest alias and launcher filter`() {
        val aliases = manifestAliases()

        appIconDefinitions.forEach { definition ->
            val alias = aliases.single {
                it.attribute("android:name") == ".ui.main.${definition.componentSuffix}"
            }
            alias.attribute("android:enabled") shouldBe definition.defaultEnabled.toString()
            alias.attribute("android:icon") shouldBe "@mipmap/${definition.mipmapName}"
            alias.attribute("android:roundIcon") shouldBe "@mipmap/${definition.mipmapName}"
            alias.attribute("android:targetActivity") shouldBe ".ui.main.MainActivity"
            alias.elements("action").any { it.attribute("android:name") == "android.intent.action.MAIN" } shouldBe true
            alias.elements("category").any { it.attribute("android:name") == "android.intent.category.LAUNCHER" } shouldBe true
        }

        aliases.count { it.attribute("android:enabled") == "true" } shouldBe 1
    }

    @Test
    fun `every adaptive icon and referenced drawable exists`() {
        appIconDefinitions.forEach { definition ->
            val mipmap = readXml(projectFile("app/src/main/res/mipmap/${definition.mipmapName}.xml"))
            val layers = listOf("background", "foreground", "monochrome").map { mipmap.element(it) }
            layers.forEach { layer ->
                val reference = layer.attribute("android:drawable")
                reference.startsWith("@drawable/") shouldBe true
                projectFile("app/src/main/res/drawable/${reference.removePrefix("@drawable/")}.xml").isFile shouldBe true
            }
        }
    }

    @Test
    fun `legacy icon keeps its original artwork resources isolated`() {
        val legacy = readXml(projectFile("app/src/main/res/mipmap/ic_launcher_legacy.xml"))

        legacy.element("background").attribute("android:drawable") shouldBe "@drawable/ic_launcher_background_legacy"
        legacy.element("foreground").attribute("android:drawable") shouldBe "@drawable/ic_launcher_foreground_legacy"
        legacy.element("monochrome").attribute("android:drawable") shouldBe "@drawable/ic_launcher_monochrome_legacy"
    }

    @Test
    fun `paper icon uses its dark foreground variant`() {
        val paper = readXml(projectFile("app/src/main/res/mipmap/ic_launcher_paper.xml"))
        paper.element("foreground").attribute("android:drawable") shouldBe "@drawable/ic_launcher_foreground_paper"
    }

    @Test
    fun `frozen book vectors share their optical centering and scale`() {
        val vectors = listOf(
            "app/src/main/res/drawable/ic_launcher_foreground.xml",
            "app/src/main/res/drawable/ic_launcher_foreground_paper.xml",
            "app/src/main/res/drawable/ic_launcher_monochrome.xml",
            "app/src/main/res/drawable/ic_houri.xml",
            "app/src/main/res/drawable/ic_houri_dark.xml",
            "app/src/debug/res/drawable/ic_launcher_foreground.xml",
            "app/src/beta/res/drawable/ic_launcher_foreground.xml",
        )

        vectors.forEach { path ->
            val groups = readXml(projectFile(path)).getElementsByTagName("group").asElements()
            val artwork = groups.single()
            artwork.attribute("android:translateY") shouldBe "1.5"
            artwork.attribute("android:scaleX") shouldBe "0.88"
            artwork.attribute("android:scaleY") shouldBe "0.88"
        }
    }

    @Test
    fun `repository vector shares the launcher optical centering and scale`() {
        val svg = readXml(projectFile(".github/readme-images/hyoukan-icon.svg"))
        val artwork = svg.getElementsByTagName("g").asElements().first()

        artwork.attribute("transform") shouldBe
            "translate(0 1.5) translate(54 54) scale(0.88) translate(-54 -54)"
    }

    @Test
    fun `default and legacy choices have user-facing labels`() {
        val strings = readXml(projectFile("i18n-kmk/src/commonMain/moko-resources/base/strings.xml"))
        val labels = strings.getElementsByTagName("string").asElements()
            .associate { it.attribute("name") to it.textContent }

        labels["pref_app_icon_default"] shouldBe "Glacier"
        labels["pref_app_icon_legacy"] shouldBe "Hyoukan (legacy)"
    }

    private fun manifestAliases(): List<Element> = readXml(projectFile("app/src/main/AndroidManifest.xml"))
        .getElementsByTagName("activity-alias")
        .asElements()

    private fun readXml(file: File): Document {
        val factory = DocumentBuilderFactory.newInstance().apply {
            setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
        }
        return factory.newDocumentBuilder().parse(file)
    }

    private fun Document.element(tag: String): Element = getElementsByTagName(tag).asElements().single()

    private fun Element.attribute(name: String): String = getAttribute(name)

    private fun Element.elements(tag: String): List<Element> = getElementsByTagName(tag).asElements()

    private fun org.w3c.dom.NodeList.asElements(): List<Element> =
        (0 until length).map(::item).filterIsInstance<Element>()

    private fun projectFile(relativePath: String): File =
        generateSequence(File(".").absoluteFile) { it.parentFile }
            .map { it.resolve(relativePath) }
            .firstOrNull(File::exists)
            ?: error("Could not locate $relativePath from ${File(".").absolutePath}")
}
