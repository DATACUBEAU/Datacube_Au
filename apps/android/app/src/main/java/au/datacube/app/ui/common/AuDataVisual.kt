package au.datacube.app.ui.common

import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import au.datacube.app.data.rag.*
import kotlin.math.*

private fun number(value: Double): String = formatAuVisualNumber(value)

@Composable
internal fun AuNumericPlot(data: AuPlotData) {
    val ink = MaterialTheme.colorScheme.onSurface
    val accent = MaterialTheme.colorScheme.primary
    val grid = MaterialTheme.colorScheme.outlineVariant
    val bounds = remember(data) {
        fun extent(values: List<Double>): Pair<Double,Double> {
            val lo=values.min(); val hi=values.max()
            val pad=if(lo==hi) max(1.0,abs(lo)*.05) else (hi-lo)*.06
            return lo-pad to hi+pad
        }
        extent(data.series.map { it.x }) to extent(data.series.map { it.y })
    }
    val (xTicks,yTicks) = remember(bounds) {
        auPlotAxisTicks(bounds.first.first, bounds.first.second) to
            auPlotAxisTicks(bounds.second.first, bounds.second.second)
    }
    Column(Modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(6.dp)) {
        Text(data.title,style=MaterialTheme.typography.titleMedium)
        Text(data.yLabel,style=MaterialTheme.typography.labelMedium)
        Canvas(Modifier.fillMaxWidth().aspectRatio(1.45f).semantics {
            contentDescription="${data.title}. ${data.series.size} points. Horizontal axis ${data.xLabel}: ${xTicks.joinToString { it.second }}. Vertical axis ${data.yLabel}: ${yTicks.joinToString { it.second }}."
        }) {
            val left=62.dp.toPx(); val right=(size.width-12.dp.toPx()).coerceAtLeast(left+1)
            val top=12.dp.toPx(); val bottom=(size.height-28.dp.toPx()).coerceAtLeast(top+1)
            val (xRange,yRange)=bounds
            fun x(v:Double)=left+((v-xRange.first)/(xRange.second-xRange.first)).toFloat()*(right-left)
            fun y(v:Double)=bottom-((v-yRange.first)/(yRange.second-yRange.first)).toFloat()*(bottom-top)
            val paint=Paint(Paint.ANTI_ALIAS_FLAG).apply { color=ink.toArgb();textSize=10.dp.toPx() }
            // Fit distinct labels to their axis slots rather than silently rounding
            // different measurements to the same visible number.
            fun fitLabel(label: String, width: Float) {
                paint.textSize = 10.dp.toPx()
                val measured = paint.measureText(label)
                if (measured > width && width > 0f) paint.textSize *= width / measured
            }
            xTicks.forEach { (xv, label) ->
                drawLine(grid,Offset(x(xv),top),Offset(x(xv),bottom),1.dp.toPx())
                fitLabel(label, (right-left)/4f-2.dp.toPx())
                drawContext.canvas.nativeCanvas.drawText(label,(x(xv)-paint.measureText(label)/2).coerceIn(0f,(size.width-paint.measureText(label)).coerceAtLeast(0f)),bottom+15.dp.toPx(),paint)
            }
            yTicks.forEach { (yv, label) ->
                drawLine(grid,Offset(left,y(yv)),Offset(right,y(yv)),1.dp.toPx())
                fitLabel(label, left-5.dp.toPx())
                drawContext.canvas.nativeCanvas.drawText(label,2.dp.toPx(),y(yv)+3.dp.toPx(),paint)
            }
            if(0.0 in xRange.first..xRange.second) drawLine(ink,Offset(x(0.0),top),Offset(x(0.0),bottom),1.dp.toPx())
            if(0.0 in yRange.first..yRange.second) drawLine(ink,Offset(left,y(0.0)),Offset(right,y(0.0)),1.dp.toPx())
            val points=data.series.map { Offset(x(it.x),y(it.y)) }
            if(!data.scatter) points.zipWithNext().forEach { (a,b) -> drawLine(accent,a,b,2.dp.toPx()) }
            if(data.scatter || points.size<=32) points.forEach { drawCircle(accent,3.dp.toPx(),it) }
        }
        Text(data.xLabel,style=MaterialTheme.typography.labelMedium)
    }
}

/** Node IDs describe relationships; no inferred edges or model-supplied coordinates. */
@Composable
internal fun AuRelationshipMap(data: AuMapData) {
    val ink=MaterialTheme.colorScheme.onSurface
    val edge=MaterialTheme.colorScheme.primary
    val fill=MaterialTheme.colorScheme.surfaceVariant
    val outline=MaterialTheme.colorScheme.outline
    Column(Modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(6.dp)) {
        Text(data.title,style=MaterialTheme.typography.titleMedium)
        Canvas(Modifier.fillMaxWidth().height(maxOf(220, data.nodes.size*44).dp).semantics {
            contentDescription=data.edges.joinToString("; ") { e ->
                "${data.nodes.first{it.id==e.from}.label} ${e.label} ${data.nodes.first{it.id==e.to}.label}"
            }
        }) {
            // Convex perimeter placement keeps chords away from unrelated nodes.
            // Edge crossings are possible, but never introduce extra graph vertices.
            val count=data.nodes.size
            val boxW=size.width*if(count<=4) .30f else .23f
            val boxH=44.dp.toPx().coerceAtMost(size.height*.22f)
            val radiusX=(size.width-boxW)/2-5.dp.toPx()
            val radiusY=(size.height-boxH)/2-5.dp.toPx()
            val centers=data.nodes.mapIndexed { i,n ->
                val angle=if(count==2) i*PI else 2*PI*i/count-PI/2
                n.id to Offset(size.width/2+radiusX*cos(angle).toFloat(),size.height/2+radiusY*sin(angle).toFloat())
            }.toMap()
            val paint=Paint(Paint.ANTI_ALIAS_FLAG).apply { color=ink.toArgb();textSize=11.dp.toPx();typeface=Typeface.create("sans-serif",Typeface.NORMAL) }
            fun border(a:Offset,b:Offset):Offset {
                val d=b-a
                val factor=minOf(if(abs(d.x)>0) boxW/2/abs(d.x) else Float.MAX_VALUE,if(abs(d.y)>0) boxH/2/abs(d.y) else Float.MAX_VALUE)
                return a+d*factor
            }
            data.edges.forEachIndexed { i,e ->
                val a=centers.getValue(e.from);val b=centers.getValue(e.to)
                val direction=b-a
                val reverse=data.edges.any { it.from==e.to && it.to==e.from }
                val shift=if(reverse && direction.getDistance()>1f)
                    Offset(-direction.y,direction.x)/direction.getDistance()*4.dp.toPx() else Offset.Zero
                val start=border(a,b)+shift;val end=border(b,a)+shift
                drawLine(edge,start,end,1.5.dp.toPx())
                val delta=end-start
                val len=delta.getDistance()
                if(len>1) {
                    val u=delta/len; val v=Offset(-u.y,u.x); val tip=7.dp.toPx()
                    drawLine(edge,end,end-u*tip+v*tip*.5f,1.5.dp.toPx())
                    drawLine(edge,end,end-u*tip-v*tip*.5f,1.5.dp.toPx())
                }
                val middle=(start+end)/2f
                val dot=9.dp.toPx()
                drawCircle(fill,dot,middle)
                drawCircle(edge,dot,middle,style=Stroke(1.dp.toPx()))
                val label=(i+1).toString()
                paint.textSize=9.dp.toPx()
                drawContext.canvas.nativeCanvas.drawText(label,middle.x-paint.measureText(label)/2,middle.y-(paint.ascent()+paint.descent())/2,paint)
            }
            data.nodes.forEach { n ->
                val c=centers.getValue(n.id);val top=Offset(c.x-boxW/2,c.y-boxH/2)
                drawRoundRect(fill,top,Size(boxW,boxH),CornerRadius(8.dp.toPx()))
                drawRoundRect(outline,top,Size(boxW,boxH),CornerRadius(8.dp.toPx()),style=Stroke(1.dp.toPx()))
                // Fit long labels without clipping. Full text is also provided below in the relationship key.
                val label=n.label
                paint.textSize=11.dp.toPx()
                val maxWidth=(boxW-10.dp.toPx()).coerceAtLeast(1f)
                if(paint.measureText(label)>maxWidth) paint.textSize=(paint.textSize*maxWidth/paint.measureText(label)).coerceAtLeast(7.dp.toPx())
                val displayed=android.text.TextUtils.ellipsize(label,android.text.TextPaint(paint),maxWidth,android.text.TextUtils.TruncateAt.END).toString()
                drawContext.canvas.nativeCanvas.drawText(displayed,c.x-paint.measureText(displayed)/2,c.y-(paint.ascent()+paint.descent())/2,paint)
            }
        }
        Text("Relationships",style=MaterialTheme.typography.labelMedium)
        val names=data.nodes.associate { it.id to it.label }
        data.edges.forEachIndexed { index,e -> Text("${index+1}. ${names[e.from]} → ${names[e.to]}: ${e.label}",style=MaterialTheme.typography.bodySmall) }
    }
}

@Composable
internal fun AuTimeline(data: AuTimelineData) {
    val accent=MaterialTheme.colorScheme.primary
    Column(Modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(4.dp)) {
        Text(data.title,style=MaterialTheme.typography.titleMedium)
        data.events.forEachIndexed { index, event ->
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                Canvas(Modifier.width(24.dp).fillMaxHeight()) {
                    val x=size.width/2
                    val y=minOf(22.dp.toPx(),size.height/2)
                    if(index>0) drawLine(accent,Offset(x,0f),Offset(x,y),2.dp.toPx())
                    if(index<data.events.lastIndex) drawLine(accent,Offset(x,y),Offset(x,size.height),2.dp.toPx())
                    drawCircle(accent,5.dp.toPx(),Offset(x,y))
                }
                Surface(Modifier.weight(1f),shape=RoundedCornerShape(12.dp),
                    border=BorderStroke(1.dp,MaterialTheme.colorScheme.outlineVariant),
                    color=MaterialTheme.colorScheme.surfaceVariant.copy(alpha=.45f)) {
                    Column(Modifier.padding(10.dp),verticalArrangement=Arrangement.spacedBy(4.dp)) {
                        Text(event.time,color=accent,style=MaterialTheme.typography.labelMedium)
                        Text(event.event,style=MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        }
        Text("Ordered events · spacing is not proportional to time",style=MaterialTheme.typography.labelSmall)
    }
}

@Composable
internal fun AuLearningSimulation(kind: AuSimulationKind) {
    if(kind==AuSimulationKind.UNIT_CIRCLE) { AuUnitCircleSimulation(); return }
    var a by remember(kind) { mutableFloatStateOf(1f) }
    var b by remember(kind) { mutableFloatStateOf(0f) }
    var c by remember(kind) { mutableFloatStateOf(0f) }
    var length by remember(kind) { mutableFloatStateOf(1f) }
    var gravity by remember(kind) { mutableFloatStateOf(9.81f) }
    val plot=remember(kind,a,b,c,length,gravity) {
        when(kind) {
            AuSimulationKind.UNIT_CIRCLE -> error("Unit circle uses its own renderer")
            AuSimulationKind.QUADRATIC -> AuQuadratic(a.toDouble(),b.toDouble(),c.toDouble()).plot()
            AuSimulationKind.PENDULUM -> AuPendulum(length.toDouble(),gravity.toDouble()).plot()
        }
    }
    Column(Modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(5.dp)) {
        Text(kind.title,style=MaterialTheme.typography.titleMedium)
        Text(kind.description,style=MaterialTheme.typography.bodySmall)
        Text("Illustrative adjustable model · not measured source data",style=MaterialTheme.typography.labelSmall)
        AuDiagramInspector(kind.title) { AuNumericPlot(plot) }
        when(kind) {
            AuSimulationKind.UNIT_CIRCLE -> Unit
            AuSimulationKind.QUADRATIC -> {
                Parameter("a",a,-3f..3f,{a=it})
                Parameter("b",b,-4f..4f,{b=it})
                Parameter("c",c,-5f..5f,{c=it})
                if(a!=0f) Text("Vertex x = "+number(-b.toDouble()/(2*a)),style=MaterialTheme.typography.bodySmall)
                else Text("a = 0: linear or constant function.",style=MaterialTheme.typography.bodySmall)
            }
            AuSimulationKind.PENDULUM -> {
                Parameter("Length (m)",length,.25f..3f,{length=it})
                Parameter("Gravity (m/s²)",gravity,1f..20f,{gravity=it})
                Text("Period: "+number(AuPendulum(length.toDouble(),gravity.toDouble()).period)+" s",style=MaterialTheme.typography.bodyMedium)
            }
        }
        TextButton(onClick={a=1f;b=0f;c=0f;length=1f;gravity=9.81f}) { Text("Reset simulation") }
    }
}

@Composable
private fun Parameter(label:String,value:Float,range:ClosedFloatingPointRange<Float>,change:(Float)->Unit) {
    Text(label+": "+number(value.toDouble()),style=MaterialTheme.typography.labelMedium)
    Slider(value=value,onValueChange=change,valueRange=range)
}

@Composable
private fun AuUnitCircleSimulation() {
    var degrees by remember { mutableFloatStateOf(45f) }
    val circle=AuUnitCircle(degrees.toDouble())
    Column(Modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(8.dp)) {
        Text("Unit circle",style=MaterialTheme.typography.titleMedium)
        Text("The radius is one. Its horizontal and vertical projections are cosine and sine.",style=MaterialTheme.typography.bodySmall)
        AuDiagramInspector("Unit circle") { UnitCircleDrawing(circle) }
        Parameter("Angle (degrees)",degrees,0f..360f,{degrees=it})
        Text("cos θ = "+number(circle.x)+"   sin θ = "+number(circle.y),style=MaterialTheme.typography.bodyMedium)
        Text("tan θ = "+(circle.tangent?.let { number(it) } ?: "undefined"),style=MaterialTheme.typography.bodyMedium)
        Text("sin² θ + cos² θ = 1",style=MaterialTheme.typography.bodySmall)
        TextButton(onClick={degrees=45f}) { Text("Reset simulation") }
    }
}

@Composable
private fun UnitCircleDrawing(circle: AuUnitCircle) {
    val ink=MaterialTheme.colorScheme.onSurface
    val accent=MaterialTheme.colorScheme.primary
    val secondary=MaterialTheme.colorScheme.tertiary
    val grid=MaterialTheme.colorScheme.outlineVariant
    Canvas(Modifier.fillMaxWidth().aspectRatio(1.15f).semantics {
        contentDescription="Angle "+number(circle.degrees)+" degrees. Cosine "+number(circle.x)+", sine "+number(circle.y)+"."
    }) {
        val center=Offset(size.width/2,size.height/2)
        val radius=(minOf(size.width,size.height)/2-28.dp.toPx()).coerceAtLeast(1f)
        val point=center+Offset(circle.x.toFloat()*radius,-circle.y.toFloat()*radius)
        val projection=Offset(point.x,center.y)
        drawCircle(grid,radius,center,style=Stroke(1.5.dp.toPx()))
        drawLine(grid,Offset(center.x-radius-12.dp.toPx(),center.y),Offset(center.x+radius+12.dp.toPx(),center.y),1.dp.toPx())
        drawLine(grid,Offset(center.x,center.y-radius-12.dp.toPx()),Offset(center.x,center.y+radius+12.dp.toPx()),1.dp.toPx())
        val triangle=androidx.compose.ui.graphics.Path().apply { moveTo(center.x,center.y);lineTo(projection.x,projection.y);lineTo(point.x,point.y);close() }
        drawPath(triangle,accent.copy(alpha=.12f))
        drawLine(accent,center,projection,3.dp.toPx())
        drawLine(secondary,projection,point,3.dp.toPx())
        drawLine(ink,center,point,2.dp.toPx())
        drawArc(accent,0f,-circle.degrees.toFloat(),false,center-Offset(radius*.24f,radius*.24f),Size(radius*.48f,radius*.48f),style=Stroke(2.dp.toPx()))
        drawCircle(accent,4.dp.toPx(),point)
        val paint=Paint(Paint.ANTI_ALIAS_FLAG).apply { color=ink.toArgb();textSize=11.dp.toPx() }
        val label="("+number(circle.x)+", "+number(circle.y)+")"
        val x=(point.x-paint.measureText(label)/2).coerceIn(0f,(size.width-paint.measureText(label)).coerceAtLeast(0f))
        drawContext.canvas.nativeCanvas.drawText(label,x,(point.y-10.dp.toPx()).coerceAtLeast(12.dp.toPx()),paint)
    }
}
