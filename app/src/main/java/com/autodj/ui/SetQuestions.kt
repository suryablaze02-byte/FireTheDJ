package com.autodj.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.KeyboardArrowLeft
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.draw.scale
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.util.UnstableApi
import com.autodj.analysis.Genres
import com.autodj.analysis.Languages
import com.autodj.dj.SetBuilder
import com.autodj.dj.SetLength
import com.autodj.dj.SetPart
import com.autodj.remote.YouTubeStreams

/**
 * Build me a set's three questions, a screen each: genres, length, languages. [onBuild] gets the answers.
 * The phone and the TV both show this; with a [remote] each screen starts on its first answer.
 */
@UnstableApi
@Composable
fun SetQuestions(maker: SetMaker, artwork: Map<String, String>, onBuild: (SetAsk) -> Unit, onBack: () -> Unit, remote: Boolean = false) {
    val first = remember { FocusRequester() }
    var step by rememberSaveable { mutableIntStateOf(0) }
    var genres by rememberSaveable { mutableStateOf(listOf<String>()) }
    var bangers by rememberSaveable { mutableStateOf(false) }
    var length by rememberSaveable { mutableStateOf(SetLength.ONE_HOUR) }
    var languages by rememberSaveable { mutableStateOf(listOf<String>()) }
    // In the order they are shown, so the same answers always read the same.
    val ask = SetAsk(SetMaker.GENRES.filter { it in genres }, length, SetMaker.LANGUAGES.filter { it in languages }, bangers)
    val back: () -> Unit = { if (step > 0) step -= 1 else onBack() }
    BackHandler(onBack = back)
    if (remote) LaunchedEffect(step) { runCatching { first.requestFocus() } }
    when (step) {
        0 -> Question(
            0, "What are we dancing to?", "Pick one or mix a few.", back,
            button = if (genres.isEmpty()) "Pick a genre" else "Next · ${genres.size} genre${if (genres.size == 1) "" else "s"}",
            enabled = genres.isNotEmpty(), onButton = { step = 1 },
            above = { OnlyBangersRow(bangers, { bangers = it }, Modifier.remoteFocus(RoundedCornerShape(16.dp)), hint = "The hits everyone knows") },
        ) { columns ->
            Grid(SetMaker.GENRES, columns) { g, m -> GenreCard(g, g in genres, maker, artwork, m.firstAt(first, g == SetMaker.GENRES.first())) { genres = genres.toggled(g) } }
        }
        1 -> Question(1, "How long is the party?", "The DJ paces the set to fit.", back, "Next · ${length.phrase}", onButton = { step = 2 }) { columns ->
            Column(Modifier.selectableGroup()) {
                Grid(SetLength.entries, columns / 2) { l, m -> LengthCard(l, l == length, m.firstAt(first, l == length)) { length = l } }
            }
        }
        else -> Question(2, "Who should be singing?", "Pick one or mix a few languages.", back, "Build my set", onButton = { onBuild(ask) }) { columns ->
            AnyLanguage(languages.isEmpty(), Modifier.focusRequester(first)) { languages = emptyList() }
            Grid(SetMaker.LANGUAGES, columns) { l, m -> LanguageCard(l, l in languages, m) { languages = languages.toggled(l) } }
            val online = remember { YouTubeStreams.supported() }
            Text(
                if (online) "Uses about ${maker.megabytes(ask)} MB of data." else "Uses your songs. Finding more needs Android 13.",
                color = Glass.Muted, fontSize = 14.sp, modifier = Modifier.align(Alignment.CenterHorizontally).padding(top = 4.dp),
            )
        }
    }
}

private fun Modifier.firstAt(focus: FocusRequester, here: Boolean) = if (here) focusRequester(focus) else this

/** Shows where a remote or a keyboard is: a little larger, with a ring. Touch never focuses, so it changes nothing there. */
@Composable
internal fun Modifier.remoteFocus(shape: Shape): Modifier {
    var focused by remember { mutableStateOf(false) }
    return onFocusChanged { focused = it.isFocused }.scale(if (focused) 1.03f else 1f)
        .then(if (focused) Modifier.border(4.dp, Glass.Text, shape) else Modifier)
}

private fun List<String>.toggled(one: String) = if (one in this) this - one else this + one

/**
 * One question's screen: how far along, the question, its answers scrolling, and the button fixed
 * under them. [above] sits just over the button. On a short screen (a phone on its side) the
 * heading and [above] scroll too, or there would be no room left for the answers.
 */
@Composable
private fun Question(
    step: Int, title: String, sub: String, onBack: () -> Unit, button: String, enabled: Boolean = true, onButton: () -> Unit,
    above: @Composable () -> Unit = {}, answers: @Composable ColumnScope.(columns: Int) -> Unit,
) {
    BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        val short = maxHeight < 560.dp
        val columns = if (maxWidth >= 640.dp) 4 else 2
        Column(Modifier.widthIn(max = 900.dp).fillMaxSize().padding(horizontal = 16.dp)) {
            Row(Modifier.padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                GlassIconButton("Back", size = 48.dp, modifier = Modifier.remoteFocus(CircleShape), onClick = onBack) { Icon(Icons.Filled.KeyboardArrowLeft, null, tint = Glass.Text) }
                StepBar(step, 3, Modifier.weight(1f))
                Text("${step + 1} of 3", color = Glass.Muted, fontSize = 14.sp, modifier = Modifier.clearAndSetSemantics {})
            }
            val heading = @Composable {
                Column(Modifier.padding(top = 18.dp, bottom = 14.dp)) {
                    Text(title, color = Glass.Text, fontSize = 28.sp, lineHeight = 32.sp, fontWeight = FontWeight.Black, modifier = Modifier.semantics { heading() })
                    Text(sub, color = Glass.Muted, fontSize = 15.sp, lineHeight = 21.sp, modifier = Modifier.padding(top = 4.dp))
                }
            }
            if (!short) heading()
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(bottom = 10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (short) heading()
                answers(columns)
                if (short) above()
            }
            if (!short) above()
            StartButton(button, enabled, true, Modifier.padding(top = 10.dp, bottom = 12.dp).remoteFocus(RoundedCornerShape(30.dp)), onButton, play = false)
        }
    }
}

/** [items] in rows of [columns], the last row keeping their width. */
@Composable
private fun <T> Grid(items: List<T>, columns: Int, card: @Composable (T, Modifier) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        items.chunked(columns).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                row.forEach { card(it, Modifier.weight(1f)) }
                repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

private val CARD = RoundedCornerShape(22.dp)

/** A glass card with light of [glow] coming in at its top right corner, like a crate's. */
@Composable
private fun Modifier.setCard(on: Boolean, glow: Color, wide: Boolean = false): Modifier {
    val alpha = if (LocalGlassDark.current) 0.5f else 0.32f
    return glass(CARD, if (on) Glass.FireSelected else Glass.Fill, if (on) SolidColor(Glass.Ember) else Glass.Edge, if (on) 2.dp else 1.dp)
        .drawBehind {
            val corner = Offset(size.width, 0f)
            val reach = if (wide) size.width * 0.62f else size.minDimension
            drawCircle(Brush.radialGradient(listOf(glow.copy(alpha = alpha), Color.Transparent), corner, reach), reach, corner)
        }
}

/** The ring that fills with a tick once picked. [onPhoto]: white, over a picture. */
@Composable
private fun BoxScope.Tick(on: Boolean, onPhoto: Boolean = false) {
    val at = Modifier.align(Alignment.TopEnd).padding(12.dp).size(26.dp)
    if (on) Box(at.background(Glass.Ember, CircleShape), contentAlignment = Alignment.Center) {
        Icon(Icons.Filled.Check, null, tint = Glass.OnAccent, modifier = Modifier.size(16.dp))
    } else Box(at.background(if (onPhoto) Color.Black.copy(alpha = 0.4f) else Color.Transparent, CircleShape).border(2.dp, if (onPhoto) Color.White else Glass.Muted, CircleShape))
}

@UnstableApi
@Composable
private fun GenreCard(genre: String, on: Boolean, maker: SetMaker, artwork: Map<String, String>, modifier: Modifier, onToggle: () -> Unit) {
    val look = GENRE_LOOKS.getValue(genre)
    // The listener's own covers once there are enough for a fan; well-known ones until then.
    val mine = remember(genre, artwork) { maker.coversOf(genre).filter { it.uri in artwork } }
    Box(modifier.remoteFocus(CARD).heightIn(min = 118.dp).setCard(on, look.glow).toggleable(on, role = Role.Checkbox) { onToggle() }) {
        Column(Modifier.padding(14.dp)) {
            if (mine.size == 3) CoverFan(mine, artwork, 40.dp, Modifier.clearAndSetSemantics {}) else Fan(look.covers, 40.dp)
            Text(genre, color = Glass.Text, fontSize = 17.sp, lineHeight = 21.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 5.dp))
            Text(look.detail, color = Glass.Muted, fontSize = 13.sp, lineHeight = 17.sp)
        }
        Tick(on)
    }
}

/** Three covers fanned out, like [CoverFan], by picture id. */
@Composable
private fun Fan(covers: List<String>, size: Dp) {
    Box(Modifier.width(size * 1.9f).height(size * 1.15f)) {
        covers.forEachIndexed { i, id ->
            val shape = RoundedCornerShape(size * 0.22f)
            Box(
                Modifier.offset(x = size * 0.45f * i, y = if (i == 1) 0.dp else size * 0.08f).size(size)
                    .graphicsLayer { rotationZ = listOf(-9f, -2f, 8f)[i] }.shadow(6.dp, shape).background(Color(0xFF3A3A40), shape),
            ) { Photo(id, 160, Modifier.matchParentSize().clip(shape)) }
        }
    }
}

/** A picture from YouTube Music's image server by its [id], [px] wide; nothing while it loads or can't. */
@Composable
private fun Photo(id: String, px: Int, modifier: Modifier) {
    val image = rememberRemoteImage("https://lh3.googleusercontent.com/$id=w$px-h$px-p-l90-rj")
    if (image != null) Image(image, null, contentScale = ContentScale.Crop, modifier = modifier)
}

@Composable
private fun LengthCard(length: SetLength, on: Boolean, modifier: Modifier, onPick: () -> Unit) {
    val arc = remember(length) { SetBuilder.arcOf(length.songs) }
    Row(
        modifier.remoteFocus(CARD).heightIn(min = 112.dp).setCard(on, LENGTH_GLOWS.getValue(length), wide = true).selectable(on, role = Role.RadioButton, onClick = onPick)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(length.phrase, color = Glass.Text, fontSize = 22.sp, lineHeight = 27.sp, fontWeight = FontWeight.ExtraBold)
            Text(length.line, color = Glass.Muted, fontSize = 14.sp, lineHeight = 19.sp)
            Text("About ${length.spoken}", color = Glass.Muted, fontSize = 13.sp, modifier = Modifier.padding(top = 3.dp))
        }
        // The set's real shape: its rises, peaks (orange) and finish.
        Row(Modifier.width(104.dp).height(46.dp), verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(2.dp, Alignment.End)) {
            val bars = minOf(length.songs, MOST_BARS)
            repeat(bars) { i ->
                val at = i * (length.songs - 1) / (bars - 1)
                val high = arc.parts[at] == SetPart.PEAK || arc.parts[at] == SetPart.FINISH
                Box(
                    Modifier.weight(1f, fill = false).width(7.dp).fillMaxHeight((arc.energy[at].toFloat()).coerceIn(0.12f, 1f))
                        .background(if (high) Glass.Ember else Glass.Muted.copy(alpha = 0.45f), RoundedCornerShape(2.dp)),
                )
            }
        }
    }
}

@Composable
private fun LanguageCard(language: String, on: Boolean, modifier: Modifier, onToggle: () -> Unit) {
    val look = LANGUAGE_LOOKS.getValue(language)
    PhotoCard(on, modifier.heightIn(min = 216.dp), Role.Checkbox, onToggle, { Photo(look.photo, 540, Modifier.matchParentSize()) }) {
        Text(look.script, color = Color.White, fontSize = 20.sp, lineHeight = 26.sp, fontWeight = FontWeight.Bold)
        if (look.script != language) Text(language, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold)
        Text(look.artists, color = Color.White.copy(alpha = 0.85f), fontSize = 13.sp, lineHeight = 17.sp)
    }
}

@Composable
private fun AnyLanguage(on: Boolean, modifier: Modifier, onPick: () -> Unit) {
    PhotoCard(on, modifier.fillMaxWidth().height(112.dp), Role.RadioButton, onPick, {
        Row(Modifier.matchParentSize()) { ANY_PHOTOS.forEach { Box(Modifier.weight(1f).fillMaxHeight()) { Photo(it, 360, Modifier.matchParentSize()) } } }
    }) {
        Text("Any language", color = Color.White, fontSize = 20.sp, lineHeight = 25.sp, fontWeight = FontWeight.Bold)
        Text("Whatever fits the mix best", color = Color.White.copy(alpha = 0.85f), fontSize = 13.sp)
    }
}

/** A card that is a picture, darker toward the words at its foot so they read on any photo. */
@Composable
private fun PhotoCard(on: Boolean, modifier: Modifier, role: Role, onClick: () -> Unit, photo: @Composable BoxScope.() -> Unit, words: @Composable () -> Unit) {
    Box(modifier.remoteFocus(CARD).clip(CARD).background(Color(0xFF26262B)).toggleable(on, role = role) { onClick() }) {
        photo()
        Box(
            Modifier.matchParentSize().background(Brush.verticalGradient(0.3f to Color.Transparent, 0.9f to Color.Black.copy(alpha = 0.85f)))
                .border(if (on) 3.dp else 1.dp, if (on) Glass.Ember else Color.White.copy(alpha = 0.18f), CARD),
        )
        Tick(on, onPhoto = true)
        Column(Modifier.align(Alignment.BottomStart).padding(start = 14.dp, end = 12.dp, top = 48.dp, bottom = 12.dp)) { words() }
    }
}

/** More bars than this blur together. */
private const val MOST_BARS = 26

/** How a genre's card looks: a few words, its light, and covers of three well-known songs. */
private class GenreLook(val detail: String, val glow: Color, val covers: List<String>)

private val GENRE_LOOKS = mapOf(
    Genres.POP to GenreLook("Chart hits, party pop", Color(0xFFFF5FA2), listOf(
        "UpJ_IhBqyhQV9b2UGcDxxWDm14kRQ2eY1o9S96AGsbE7Ol8isbpbPA0Yefvg8S8ZGAX9L1g4xaj21zVJ",
        "bTWlZSenrOAYgH4r6NAzyDraWQR_wLl3OuRexJ_8h3NZUVHEilRSzUmKNa9YMOFSVcF0YtOuzKdXrt2UHg",
        "R_cjQK3wwLPEzri1jerx-79zgzGocoKvwGU3NMONaTsaMM0Idd641pfB8r5jgfpn6I8JAoFtf9RBIcI",
    )),
    Genres.HOUSE to GenreLook("Garage, disco, tech house", Color(0xFFFFB13D), listOf(
        "-jLgjaaAjbPdds5-jE3y2TTfTk3p3p7JV9sNNPFC9duVgsojuGAHcW5esx34jZxXcQvOlPRD1dGt7WRpVA",
        "k7H2OdodpH3w3mF5zv5qjA6Ge07snVSnxce3GqA85asp6wK2LI165p7mT4dwsYHJ0UyV97hcLGjvaOLRSw",
        "51AsZ2ogHVujwfoI9s8Bk9h1Q92vdeMKBoc56oRTYg7Z0NbkUbgVbi3RXMZOE_8IVQXFedXF5-2eP0A",
    )),
    Genres.TECHNO to GenreLook("Minimal, peak time", Color(0xFF8F9BFF), listOf(
        "Ud0PEUOVqsfzhFRiCZ5WpHdVQHbqFmltwJp1pZ-7bi0E-lBW3uimM453jw9DP7sTgAJwrIJ99_NkRDQY",
        "v_W1dq4qEvKi36OuT8IC_Wv7ElbcXIW5CaCtzocIGbXsazHSmqps27RJdoO75jva9rKAf9NuKW2znnys-w",
        "ponJ-utkw-9C_b7JGSjiad8znTyqGAhApurSrloHnHqfhjXZJ_LPydX9bn2gUD_csnHjMp9QxJv6upSy",
    )),
    Genres.TRANCE to GenreLook("Uplifting, psy", Color(0xFF4FD3FF), listOf(
        "MMlxrtX5OIFdAIE4pZraXpstambKgPssST7snt5pp1Xh1dmEM1OqdTH-DTqFJHPITLVFcz5LVRJ5guKQ",
        "HlWb77FFvgiZQMlPXcucuzsob-pNBi0mCUZKEX_6uUz0hackCup2KryXVOtCoorgQkOnAxOQQ77yUag",
        "cY9iWK07I-PNXj_F5xIsLYM4gpWAPwMDp37zxoVm-mHoPXAIV4a6HxMyox_SWyZZrsvaqtK47hP8Tws",
    )),
    Genres.HIPHOP to GenreLook("Rap, trap, R&B", Color(0xFFE0503A), listOf(
        "B1bVbj-AbBIJxL7RHJ2B7F9fLCv2reqD-9hPQAQf77cbWpf_a0KQM-d2zHoKCXBbjtKYBlc3-18zK4I",
        "PSIZ9cf9hpESZwcSz2ylS5I-zIREqCSagxV-X4CJqefrE0sRCktRtFw-a7PlkLygmg7k1nZREKCaSzY",
        "9Oe4acEXgmAlCKgcgI6JlSXi2Tj30u6anzvfGBrunGO-fLhBTgzy-ei1ugPJpZDD5ArKFod9H4RTA5g0",
    )),
    Genres.LATIN to GenreLook("Reggaeton, dembow", Color(0xFFFF7A2F), listOf(
        "HIGwecpHHZw6BARsFH1exWb6aSCZdCKAa0NzZkcCR47nT18i30o7-Le-qvLjlQKvckMaMNKndH9HXNc",
        "Iysj4pTBhx_j4Uk2xzUoq6IN9rfnb6GlaZp9g4rvLndsJXLY5IxpIlX3YHC_at2h6lVdMNkoLplmWvhfkQ",
        "Ao6HZJhSwmVZJ2TzgOtqLQ1j1iEKshnw5SA9G8aMwCpy-rNqE5UYFwVrSEEFt5nNOtPayoNJA4e20S9LmA",
    )),
    Genres.DNB to GenreLook("Jungle, liquid", Color(0xFF59E07E), listOf(
        "RbP_HQM-uY-LtIZi8PhuD8ISFLshyhL83YnUVMJfHO0EYW27iPJB_XPO5vWA_uXZYQOCp6VrvLCsxr5w",
        "vsh7PV7KCZj9Gc1CLPII6mZnFbp9dDa4iww5dfd6fYsL7nqEtxzr2Z2LyPeLbXkepozYZn4B9wOq8MmiEg",
        "tRSIutCFDAnbPTZfTWcV9SffhC39HNZ-8X66-TA9aH0epJiFRT5RZaMppb9Ch3nOYrRDdhBxN1IvU7b6gA",
    )),
    Genres.CHILL to GenreLook("Lounge, easy dance", Color(0xFF7CC4FF), listOf(
        "yp7-teSZS1K7BnalU7-JfwNaUzqmwpr-BPSkexKFa3sP5Qg2EvwhAi3avIAw87je6LSCwiY6H-C667bLBQ",
        "FtKxpe4wQSomNk3HGvUMyqHTyy6h56Oey4dJhPJeioRIMCvXVj1pRCHo1zBCTYYoRXQEVgNDfhB1Hg2O",
        "yKCOoF6w7gjRMyk6185-99JBooAaEnZBA__6yVGsRCt64jyUpdqceMC18NUgpsdbBZehkSBe9XtTOI4",
    )),
    Genres.ROCK to GenreLook("Indie, metal", Color(0xFFD94545), listOf(
        "lkNJVMp3siDfSw_zVYj3tE6fQS7G6Gj2gzoxrIwS7K4TwqmL_uSBb9-PKACNLIP_7XLQib4tC5XwWbpD",
        "weYQWfEwWNPOuAm34geXN1LkSYPlsJay78NnQgHC3PKsyZcdvBHIsMtqoFh3rioA4XgMdHMQd3h6vH6mbA",
        "soFyZYOggw-Ae05b91WiVDnq9ahXLOrNJiR4wWiQemfclVliG_BHht1bH6f0cjLB0KzKlyGBTsPrtQEn",
    )),
)

/** From dusk to sunrise. */
private val LENGTH_GLOWS = mapOf(
    SetLength.HALF_HOUR to Color(0xFFFF5FA2), SetLength.ONE_HOUR to Color(0xFFB45AFF), SetLength.TWO_HOURS to Color(0xFF6A6BFF),
    SetLength.THREE_HOURS to Color(0xFF2F6BFF), SetLength.FOUR_HOURS to Color(0xFFFF9F0A),
)

/** A language in its own script, three of its artists, and the first one's picture. */
private class LanguageLook(val script: String, val artists: String, val photo: String)

private val LANGUAGE_LOOKS = mapOf(
    Languages.ENGLISH to LanguageLook("English", "Bruno Mars, Dua Lipa, The Weeknd", "hnefGBrazRhn4Z92bdSZBUENl40ONjRiVDsmZKZh-WZ2iCKE-2c7KKR7SNcZfzLHoRyB3E6as8L87YA"),
    Languages.HINDI to LanguageLook("हिन्दी", "Arijit Singh, Badshah, Neha Kakkar", "W_yOqnKSDYyeVOY_AsXhuAtb6rW3vCL3GtJ9DA1GxWOrJfyeSOqzvTv_TkFHijdkVPXWutASBlRFPg"),
    Languages.TELUGU to LanguageLook("తెలుగు", "Devi Sri Prasad, Mangli, Thaman S", "Jn3s6U5foBczx3HoJuiVN6euF7QRB1b8rsp3lecxZ7EwumQ-27E_iR2uu8fJV0H6cctb74s5nut_dhM"),
    Languages.PUNJABI to LanguageLook("ਪੰਜਾਬੀ", "AP Dhillon, Diljit Dosanjh, Karan Aujla", "yJh1MZL2FvtJz3YeDAUhTRpfdUSwdotWw8XmB_An-4coKiVG4pDpUGRAPV7ooqmzBP4HAWrtjPyAfI4"),
)

/** Bruno Mars, Badshah, Mangli and AP Dhillon. */
private val ANY_PHOTOS = listOf(
    "hnefGBrazRhn4Z92bdSZBUENl40ONjRiVDsmZKZh-WZ2iCKE-2c7KKR7SNcZfzLHoRyB3E6as8L87YA",
    "bbR8znm7CX07mCGQH-M484ckFRaKkSmTjwrwuFZxQUBy7Uc5gQcintkpqDXCuSX0DdLLg2aPskZhC2s",
    "4AjcBCKuhDVQEMbGanURfGRNdZN2gqMTZv0GQPC1mYpMuPBQQB-StlzS4a-FqmJS1xGHxrsq5Tbd5ZE",
    "yJh1MZL2FvtJz3YeDAUhTRpfdUSwdotWw8XmB_An-4coKiVG4pDpUGRAPV7ooqmzBP4HAWrtjPyAfI4",
)
