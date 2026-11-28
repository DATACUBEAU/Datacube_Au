package au.datacube.app.ui.common

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import kotlin.math.PI
import kotlin.math.sin
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import au.datacube.app.data.rag.AuFigure
import au.datacube.app.data.rag.AuFigurePose
import au.datacube.app.data.rag.AuPeopleScene

@Composable
internal fun AuPeopleIllustration(scene: AuPeopleScene) {
    Column(Modifier.fillMaxWidth(), verticalArrangement=Arrangement.spacedBy(8.dp)) {
        Text(scene.title,style=MaterialTheme.typography.titleMedium)
        scene.figures.chunked(2).forEach { pair ->
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                pair.forEach { figure ->
                    Surface(Modifier.weight(1f),shape=RoundedCornerShape(14.dp),
                        border=BorderStroke(1.dp,MaterialTheme.colorScheme.outlineVariant),
                        color=MaterialTheme.colorScheme.surfaceVariant.copy(alpha=.35f)) {
                        Column(Modifier.padding(10.dp),verticalArrangement=Arrangement.spacedBy(6.dp)) {
                            AnimatedFigure(figure)
                            Text(figure.label,style=MaterialTheme.typography.titleSmall)
                            Text(figure.explanation,style=MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
        }
        Text("Conceptual human-figure illustration",style=MaterialTheme.typography.labelSmall)
    }
}

@Composable
private fun AnimatedFigure(figure: AuFigure) {
    val canAnimate=figure.pose==AuFigurePose.WALK || figure.pose==AuFigurePose.RAISE_HAND
    val progress=remember(figure) { Animatable(0f) }
    var playing by remember(figure) { mutableStateOf(false) }
    LaunchedEffect(playing,figure) {
        if(playing) {
            progress.snapTo(0f)
            progress.animateTo(1f,tween(durationMillis=2200,easing=LinearEasing))
            playing=false
        }
    }
    FigureCanvas(figure,progress.value)
    if(canAnimate) {
        TextButton(onClick={playing=!playing},modifier=Modifier.fillMaxWidth()) {
            Text(if(playing) "Stop motion" else "Play demonstration")
        }
        Text("Illustrative motion",style=MaterialTheme.typography.labelSmall)
    }
}

@Composable
private fun FigureCanvas(figure: AuFigure, phase: Float = 0f) {
    val ink=MaterialTheme.colorScheme.onSurface
    val accent=MaterialTheme.colorScheme.primary
    val soft=MaterialTheme.colorScheme.primaryContainer
    val muted=MaterialTheme.colorScheme.outlineVariant
    Canvas(Modifier.fillMaxWidth().height(135.dp).semantics {
        contentDescription=figure.label+": "+figure.explanation
    }) {
        val scale=minOf(size.width/120f,size.height/130f)
        val origin=Offset((size.width-120*scale)/2,(size.height-130*scale)/2)
        fun p(x:Float,y:Float)=origin+Offset(x*scale,y*scale)
        fun limb(x:Float,y:Float,x2:Float,y2:Float) {
            drawLine(ink,p(x,y),p(x2,y2),4.5f*scale,StrokeCap.Round)
        }
        drawLine(muted,p(8f,119f),p(112f,119f),1.2f*scale)
        val sitting=figure.pose==AuFigurePose.SIT
        val pushing=figure.pose==AuFigurePose.PUSH
        val hx=if(pushing) 50f else 58f
        val shoulder=if(sitting) 44f else 39f
        val hip=if(sitting) 80f else 75f
        drawCircle(soft,12*scale,p(hx,shoulder-17))
        drawCircle(ink,12*scale,p(hx,shoulder-17),style=Stroke(2.5f*scale))
        limb(hx,shoulder-4,hx,shoulder)
        val hipX=if(pushing) 37f else hx
        drawLine(accent,p(hx,shoulder),p(hipX,hip),9*scale,StrokeCap.Round)
        when(figure.pose) {
            AuFigurePose.STAND -> { limb(hx,shoulder,40f,63f);limb(hx,shoulder,76f,63f);limb(hipX,hip,45f,116f);limb(hipX,hip,72f,116f) }
            AuFigurePose.WALK -> {
                val swing=sin(phase*2*PI).toFloat()
                limb(hx,shoulder,40f+12*swing,56f)
                limb(40f+12*swing,56f,36f+20*swing,71f)
                limb(hx,shoulder,76f-12*swing,56f)
                limb(76f-12*swing,56f,80f-20*swing,71f)
                limb(hipX,hip,46f-16*swing,96f)
                limb(46f-16*swing,96f,45f-27*swing,116f)
                limb(hipX,hip,70f+16*swing,96f)
                limb(70f+16*swing,96f,71f+27*swing,116f)
            }
            AuFigurePose.POINT -> { limb(hx,shoulder,38f,65f);limb(hx,shoulder,83f,40f);limb(83f,40f,105f,34f);limb(hipX,hip,45f,116f);limb(hipX,hip,72f,116f) }
            AuFigurePose.RAISE_HAND -> {
                val lift=if(phase==0f || phase==1f) 1f else (1f+ kotlin.math.cos(phase*2*PI).toFloat())/2f
                val elbowY=63f-36f*lift
                limb(hx,shoulder,37f,65f)
                limb(hx,shoulder,79f,elbowY)
                limb(79f,elbowY,79f,82f-74f*lift)
                limb(hipX,hip,45f,116f);limb(hipX,hip,72f,116f)
            }
            AuFigurePose.SIT -> {
                drawLine(muted,p(27f,83f),p(85f,83f),5*scale)
                limb(31f,86f,31f,116f);limb(81f,86f,81f,116f)
                limb(hx,shoulder,74f,64f);limb(74f,64f,88f,72f)
                limb(hipX,hip,83f,80f);limb(83f,80f,83f,115f)
            }
            AuFigurePose.PUSH -> {
                drawRect(soft,p(91f,45f),Size(23*scale,72*scale))
                drawRect(ink,p(91f,45f),Size(23*scale,72*scale),style=Stroke(2*scale))
                limb(hx,shoulder,73f,47f);limb(73f,47f,90f,48f)
                limb(hipX,hip,17f,115f);limb(hipX,hip,62f,100f);limb(62f,100f,73f,116f)
            }
        }
    }
}
