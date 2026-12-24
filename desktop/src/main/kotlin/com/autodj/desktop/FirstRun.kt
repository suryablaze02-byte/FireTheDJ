package com.autodj.desktop

import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.autodj.dj.stems.StemModel
import com.autodj.stems.Gpu
import com.autodj.ui.Glass
import com.autodj.ui.songs

/** The very first screen: music, stems, go. */
@Composable
fun FirstRun(songCount: Int, onAddFolder: () -> Unit, onDone: () -> Unit) {
    val model by StemModel.state.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { StemModel.refresh(App) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(vertical = 24.dp), Arrangement.Center, Alignment.CenterHorizontally) {
        Image(rememberVectorPainter(AppMark.icon), null, Modifier.size(92.dp))
        Text("Your music, mixed for you", Modifier.padding(top = 16.dp, bottom = 6.dp), Glass.Text, 40.sp, fontWeight = FontWeight.Bold, lineHeight = 44.sp)
        Line("Two steps, then press Start.", color = Ui.Muted, size = 17)
        Row(Modifier.padding(top = 34.dp, bottom = 28.dp).widthIn(max = 860.dp).height(330.dp), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
            Step(Icons24.folder, "Add your music", "Choose a folder, or drop songs anywhere in this window. FireTheDJ finds the beat and key of each one.") {
                if (songCount == 0) FireButton("Choose a folder", Modifier.fillMaxWidth(), onClick = onAddFolder)
                else Big("${songs(songCount)} added. Add more", onAddFolder)
            }
            Step(
                Icons24.chip, "Get full stems",
                if (Gpu.fits) "Lets the DJ pull the vocals, drums and bass apart for cleaner mixes. This PC can run it on its ${Gpu.label}." else Gpu.why,
            ) {
                if (Gpu.fits) when (val s = model) {
                    StemModel.State.Ready -> Line("Ready", Modifier.padding(vertical = 18.dp), Ui.Ember, 17, FontWeight.Bold)
                    is StemModel.State.Downloading -> Big("${s.bytes * 100 / StemModel.SIZE}%. Cancel") { StemModel.cancel() }
                    is StemModel.State.Failed -> Big("Didn't work. Try again") { StemModel.download(App) }
                    StemModel.State.Absent -> Big("Download $SIZE") { StemModel.download(App) }
                }
            }
        }
        if (songCount > 0) FireButton("Go to Mix", Modifier.padding(horizontal = 24.dp).widthIn(min = 240.dp), onClick = onDone)
        else Line("Skip for now", Modifier.clip(CircleShape).clickable(role = Role.Button, onClick = onDone).padding(horizontal = 16.dp, vertical = 10.dp), size = 16, weight = FontWeight.SemiBold)
    }
}

@Composable
private fun RowScope.Step(icon: ImageVector, title: String, text: String, action: @Composable () -> Unit) {
    Column(Modifier.weight(1f).fillMaxHeight().panel(RoundedCornerShape(28.dp)).padding(28.dp), Arrangement.spacedBy(14.dp)) {
        LineIcon(icon, 40.dp, Ui.Ember)
        Line(title, Modifier.padding(top = 6.dp), size = 23, weight = FontWeight.Bold)
        Text(text, color = Ui.Muted, fontSize = 16.sp, lineHeight = 22.sp)
        Spacer(Modifier.weight(1f))
        action()
    }
}

@Composable
private fun Big(label: String, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().height(56.dp).panel(CircleShape, Ui.Selected).clickable(role = Role.Button, onClick = onClick), Arrangement.Center, Alignment.CenterVertically) {
        Line(label, size = 17, weight = FontWeight.Bold)
    }
}
