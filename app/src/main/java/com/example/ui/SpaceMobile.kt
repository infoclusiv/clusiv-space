package com.example.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.*
import androidx.compose.ui.unit.*
import com.example.data.model.*
import com.example.util.DateFormatters
import java.text.SimpleDateFormat
import java.util.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun MapNoteReader(note: Note, images: List<String>, dismiss: () -> Unit) {
    AlertDialog(onDismissRequest = dismiss, confirmButton = {
        TextButton(onClick = dismiss) { Text("Cerrar") }
    }, title = { Text("${note.category} · Concept Map", style = MaterialTheme.typography.labelLarge) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                androidx.compose.foundation.text.selection.SelectionContainer {
                    Column {
                        Text(note.title, style = MaterialTheme.typography.titleLarge)
                        Text(note.content, modifier = Modifier.padding(top = 12.dp))
                    }
                }
                images.forEach { url ->
                    val bytes = remember(url) { runCatching {
                        android.util.Base64.decode(url.substringAfter(','), android.util.Base64.DEFAULT)
                    }.getOrNull() }
                    coil.compose.AsyncImage(model = bytes, contentDescription = "Imagen de la nota",
                        modifier = Modifier.fillMaxWidth())
                }
            }
        })
}

internal val SpaceBlue = Color(0xFF0751EE)
internal val SpaceInk = Color(0xFF101D41)
internal val SpaceSlate = Color(0xFF45516A)
internal val SpaceMist = Color(0xFFEDF5FF)
internal val SpaceIce = Color(0xFFDCEBFF)
internal val SpaceCanvas = Color(0xFFF5F8FF)
private val accents = listOf(0xFFFF9700,0xFFFD347D,0xFF04BCBF,0xFF8A27FC,0xFF39B624,0xFF275FED).map { Color(it) }
private val es = Locale.forLanguageTag("es-CO")
private fun stamp(time:Long, pattern:String) = SimpleDateFormat(pattern,es).format(Date(time))
internal fun dayAt(time:Long, offset:Int=0) = Calendar.getInstance().apply {
    timeInMillis = DateFormatters.getDayStartMillis(time)
    add(Calendar.DATE,offset)
}.timeInMillis
private fun caption(time:Long) = stamp(time,"EEEE, d 'de' MMMM").replaceFirstChar { it.uppercase() }

@Composable
internal fun SpaceHeader(title:String, today:Long, back:(()->Unit)?, search:()->Unit, settings:()->Unit) {
    Box(Modifier.fillMaxWidth().drawBehind {
        val w=size.width
        val h=size.height
        drawRect(Brush.linearGradient(listOf(Color(0xFF06217F),Color(0xFF0752D6),Color(0xFF00DCEB)), Offset(w*.3f,0f),Offset(w,h*.77f)))
        val shade=Path().apply {
            moveTo(0f,0f);lineTo(w*.73f,0f);cubicTo(w*.65f,h*.62f,w*.47f,h*.79f,0f,h*.83f);close()
        }
        drawPath(shade, Brush.verticalGradient(listOf(Color(0x44021889),Color.Transparent)))
        val wave=Path().apply {
            moveTo(0f,h*.85f);cubicTo(w*.30f,h*.86f,w*.4f,h*.96f,w*.66f,h*.69f)
            cubicTo(w*.78f,h*.57f,w*.91f,h*.55f,w,h*.64f);lineTo(w,h);lineTo(0f,h);close()
        }
        drawPath(wave,Brush.horizontalGradient(listOf(Color(0xFF75B4FF),Color(0xFF44E7F5))))
        drawRect(Brush.verticalGradient(listOf(Color.Transparent,SpaceMist),h*.79f,h))
    }.statusBarsPadding().padding(start=21.dp,end=12.dp,bottom=42.dp)) {
        Column {
            Row(Modifier.fillMaxWidth().heightIn(min=50.dp),verticalAlignment=Alignment.CenterVertically) {
                if(back!=null) IconButton(onClick=back){Icon(Icons.AutoMirrored.Filled.ArrowBack,"Volver",tint=Color.White)}
                else Canvas(Modifier.size(31.dp)) {
                    drawCircle(Color.White)
                    for ((x,y) in listOf(.5f to .32f,.33f to .62f,.67f to .62f)){
                        val center=Offset(size.width*x,size.height*y)
                        val r=size.width*.161f
                        drawCircle(Brush.linearGradient(listOf(Color(0xFF00E8D5),SpaceBlue),center-Offset(0f,r),center+Offset(0f,r)),r,center)
                    }
                }
                Text("Clusiv Space",Modifier.weight(1f).padding(start=7.dp),Color.White,17.sp,fontWeight=FontWeight.Bold,maxLines=1,overflow=TextOverflow.Ellipsis)
                IconButton(onClick=search){Icon(Icons.Default.Search,"Buscar",tint=Color.White)}
                IconButton(onClick=settings){Icon(Icons.Default.MoreVert,"Ajustes",tint=Color.White)}
            }
            Text(title,color=Color.White,fontSize=31.sp,lineHeight=37.sp,fontWeight=FontWeight.Bold,maxLines=1,overflow=TextOverflow.Ellipsis)
            if(title=="Hoy") Text(caption(today),color=Color.White,fontSize=15.sp)
        }
    }
}

@Composable
internal fun SpaceDock(selected:String, navigate:(String)->Unit, create:()->Unit) {
    val tabs=listOf("Hoy" to Icons.Filled.Home,"Agenda" to Icons.Outlined.CalendarMonth,
        "" to Icons.Default.Add,"Espacios" to Icons.Outlined.GridView,"Historial" to Icons.Outlined.History)
    Box(Modifier.navigationBarsPadding().padding(horizontal=10.dp).padding(top=3.dp,bottom=10.dp)) {
        Row(Modifier.fillMaxWidth().padding(top=12.dp).shadow(12.dp,RoundedCornerShape(30.dp),spotColor=SpaceBlue)
            .background(Brush.verticalGradient(listOf(Color(0xFFF5FAFF),SpaceIce))).border(1.dp,Color.White,RoundedCornerShape(30.dp))
            .padding(horizontal=5.dp,vertical=5.dp),verticalAlignment=Alignment.CenterVertically) {
            tabs.forEach { (name,image) ->
                if(name.isEmpty()) Spacer(Modifier.width(62.dp))
                else {
                    val active = name==selected
                    val tint=if(active) SpaceBlue else SpaceSlate
                    Column(Modifier.weight(1f).heightIn(min=57.dp).clip(RoundedCornerShape(25.dp))
                        .background(if(active) Color(0xFFD2E5FF) else Color.Transparent).clickable { navigate(name) },
                        verticalArrangement=Arrangement.Center,horizontalAlignment=Alignment.CenterHorizontally) {
                        Icon(image,null,Modifier.size(23.dp),tint)
                        Text(name,fontSize=12.sp,fontWeight=if(active) FontWeight.Bold else FontWeight.Medium,color=tint,maxLines=1)
                    }
                }
            }
        }
        Box(Modifier.align(Alignment.TopCenter).size(62.dp).shadow(12.dp,CircleShape,spotColor=SpaceBlue)
            .background(Brush.linearGradient(listOf(Color(0xFF04E1F2),SpaceBlue,Color(0xFF373BFF)),Offset(170f,0f),Offset(0f,170f)))
            .border(1.dp,Color.White,CircleShape).clickable(onClick=create),contentAlignment=Alignment.Center) {
            Icon(Icons.Default.Add,"Crear",Modifier.size(35.dp),Color.White)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SpaceCreate(onClose:()->Unit, choose:(String)->Unit) {
    ModalBottomSheet(onDismissRequest=onClose,containerColor=SpaceCanvas) {
        Text("Crear",Modifier.padding(horizontal=24.dp),color=SpaceInk,fontWeight=FontWeight.Bold,fontSize=22.sp)
        listOf("Tarea" to Icons.Outlined.CheckBox,"Recordatorio" to Icons.Outlined.Notifications,
            "Nota" to Icons.Outlined.Description,"Dictar por voz" to Icons.Default.Mic).forEach { (title,icon) ->
            Row(Modifier.fillMaxWidth().clickable { choose(title) }.padding(horizontal=24.dp,vertical=16.dp),verticalAlignment=Alignment.CenterVertically) {
                Icon(icon,null,tint=SpaceBlue)
                Text(title,Modifier.padding(start=16.dp),color=SpaceInk,fontSize=16.sp)
            }
        }
        Spacer(Modifier.height(12.dp))
    }
}

internal data class DaySlot(val item:Reminder,val due:Long)
internal fun slotsForDay(items:List<Reminder>,start:Long): List<DaySlot> {
    val end=dayAt(start,1)
    return buildList {
        for(item in items) {
            var due=item.dateTimeMillis
            if(due>=end) continue
            if(due>=start) add(DaySlot(item,due))
            if(item.isCompleted || item.recurrenceType !in listOf("DAILY","WEEKLY","MONTHLY")) continue
            while(due<end) {
                val next=runCatching { calculateNextOccurrence(item.dateTimeMillis,item.recurrenceType,
                    item.recurrenceDaysOfWeek,item.recurrenceDayOfMonth,item.recurrenceTimes,item.includeOnHolidays,
                    referenceTimeMillis=maxOf(start-1,due)) }.getOrNull() ?: break
                if(next<=due || next>=end || next<start) break
                add(DaySlot(item,next))
                due=next
            }
        }
    }.sortedBy { it.due }
}

@Composable
internal fun SpaceDay(items:List<Reminder>,day:Long,now:Long,agenda:Boolean,edit:(Reminder)->Unit,toggle:(Reminder)->Unit) {
    val slots by produceState<List<DaySlot>?>(null,items,day) {
        value=withContext(Dispatchers.Default){slotsForDay(items,day)}
    }
    val rows=slots ?: return
    val done=rows.count { it.item.isCompleted }
    Row(Modifier.fillMaxWidth().padding(horizontal=5.dp,vertical=9.dp),verticalAlignment=Alignment.CenterVertically) {
        Text(if(agenda)stamp(day,"d 'de' MMMM") else "Mi día",Modifier.weight(1f),SpaceInk,19.sp,fontWeight=FontWeight.Bold)
        Box(Modifier.width(104.dp).height(8.dp).clip(CircleShape).background(Color(0xFFB3D9FA))) {
            if(done>0) Box(Modifier.fillMaxHeight().fillMaxWidth(done.toFloat()/rows.size).clip(CircleShape).background(SpaceBlue))
        }
        Text("$done de ${rows.size}",Modifier.padding(start=12.dp),SpaceSlate,14.sp)
    }
    if(rows.isEmpty()) Box(Modifier.fillMaxSize(),contentAlignment=Alignment.Center){
        Text("Sin tareas ni recordatorios para este día",color=SpaceSlate)
    } else key(day) {
        LazyColumn(contentPadding=PaddingValues(vertical=5.dp)) {
            itemsIndexed(rows,key={_,s->"${s.item.id}:${s.due}"}) { index,slot ->
                val r=slot.item
                val doneSlot=r.isCompleted
                val late=!doneSlot && slot.due<now
                val tint=if(late)Color(0xFFD81723) else SpaceSlate
                val recurring=r.recurrenceType!="ONCE"
                val projected=slot.due!=r.dateTimeMillis
                Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min),verticalAlignment=Alignment.CenterVertically) {
                    Text(stamp(slot.due,"HH:mm"),Modifier.width(53.dp),tint,14.sp,fontWeight=FontWeight.SemiBold)
                    Canvas(Modifier.width(16.dp).fillMaxHeight()){
                        val x=center.x
                        drawLine(Color(0xFFB9CDE7),Offset(x,if(index==0)center.y else 0f),
                            Offset(x,if(index==rows.lastIndex)center.y else size.height),1.4.dp.toPx())
                        drawCircle(Color.White,6.3.dp.toPx())
                        drawCircle(accents[Math.floorMod(r.title.hashCode(),accents.size)],5.1.dp.toPx())
                    }
                    Row(Modifier.weight(1f).padding(vertical=2.5.dp).shadow(4.dp,RoundedCornerShape(16.dp),spotColor=Color(0xFF7693BA))
                        .background(Brush.horizontalGradient(listOf(Color.White,Color(0xFFF2F7FF))))
                        .border(1.dp,Color.White,RoundedCornerShape(16.dp)).clickable { edit(r) }.heightIn(min=49.dp).padding(start=13.dp),
                        verticalAlignment=Alignment.CenterVertically) {
                        Column(Modifier.weight(1f).padding(vertical=5.dp)) {
                            Text(r.title,color=tint,fontSize=15.sp,lineHeight=18.sp,maxLines=2,overflow=TextOverflow.Ellipsis,
                                textDecoration=if(doneSlot) TextDecoration.LineThrough else TextDecoration.None)
                            Row(verticalAlignment=Alignment.CenterVertically) {
                                Icon(if(r.type=="TASK")Icons.Outlined.CheckBox else Icons.Outlined.Notifications,
                                    if(r.type=="TASK")"Tarea" else "Recordatorio",Modifier.size(14.dp),SpaceSlate)
                                val detail=if(recurring) " · "+formatRecurrenceDescriptor(r).substringBefore(" (") else ""
                                Text(r.category+detail,Modifier.padding(start=4.dp),SpaceSlate,12.sp,lineHeight=16.sp,maxLines=1,overflow=TextOverflow.Ellipsis)
                            }
                        }
                        IconButton(onClick={ if(recurring) edit(r) else toggle(r) }) {
                            Icon(when {doneSlot->Icons.Filled.CheckCircle;recurring->Icons.Filled.Repeat;else->Icons.Outlined.RadioButtonUnchecked},
                                when {doneSlot->"Reabrir";projected->"Ver serie";recurring->"Editar recurrencia";else->"Completar"},
                                Modifier.size(22.dp),if(doneSlot) Color(0xFF17AC47) else if(recurring) SpaceBlue else SpaceSlate)
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SpaceWeek(day:Long,today:Long,select:(Long)->Unit) {
    var calendar by remember { mutableStateOf(false) }
    val cal=Calendar.getInstance().apply {timeInMillis=day}
    val monday=dayAt(day,-((cal.get(Calendar.DAY_OF_WEEK)+5)%7))
    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
        TextButton(onClick={calendar=true}){
            Text(stamp(day,"MMMM yyyy").replaceFirstChar{it.uppercase()})
            Icon(Icons.Default.ExpandMore,"Elegir fecha")
        }
        Spacer(Modifier.weight(1f))
        TextButton(onClick={select(today)}){Text("Hoy")}
        IconButton(onClick={select(dayAt(day,-7))}){Icon(Icons.Default.ChevronLeft,"Semana anterior")}
        IconButton(onClick={select(dayAt(day,7))}){Icon(Icons.Default.ChevronRight,"Semana siguiente")}
    }
    Row(Modifier.fillMaxWidth()){
        repeat(7){ i->
            val date=dayAt(monday,i)
            val active=date==day
            Column(Modifier.weight(1f).padding(1.dp).clip(RoundedCornerShape(18.dp))
                .background(if(active)SpaceBlue else if(date==today)SpaceIce else Color.Transparent)
                .clickable{select(date)}.padding(vertical=7.dp),horizontalAlignment=Alignment.CenterHorizontally){
                Text("LMXJVSD"[i].toString(),color=if(active)Color.White else SpaceSlate,fontSize=12.sp)
                Text(stamp(date,"d"),fontWeight=FontWeight.Bold,color=if(active)Color.White else SpaceInk)
            }
        }
    }
    if(calendar){
        val picker=rememberDatePickerState(initialSelectedDateMillis=day+cal.timeZone.getOffset(day))
        DatePickerDialog(onDismissRequest={calendar=false},confirmButton={
            TextButton(onClick={
                picker.selectedDateMillis?.let { t->
                    val utc=Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply{timeInMillis=t}
                    select(Calendar.getInstance().apply{
                        clear();set(utc.get(Calendar.YEAR),utc.get(Calendar.MONTH),utc.get(Calendar.DAY_OF_MONTH))
                    }.timeInMillis)
                }
                calendar=false
            }){Text("Ir")}
        },dismissButton={TextButton(onClick={calendar=false}){Text("Cancelar")}}){
            DatePicker(picker,showModeToggle=false)
        }
    }
}

@Composable
private fun SpaceTile(icon:ImageVector,title:String,meta:String,onClick:()->Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical=4.dp).clip(RoundedCornerShape(19.dp))
        .background(Color.White.copy(.85f)).clickable(onClick=onClick).padding(15.dp),
        verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)){
        Icon(icon,null,tint=accents[Math.floorMod(title.hashCode(),accents.size)])
        Column(Modifier.weight(1f)){
            Text(title,color=SpaceInk,fontWeight=FontWeight.Medium,maxLines=2,overflow=TextOverflow.Ellipsis)
            Text(meta,color=SpaceSlate,fontSize=12.sp,maxLines=2,overflow=TextOverflow.Ellipsis)
        }
        Icon(Icons.Filled.ChevronRight,null,tint=SpaceSlate)
    }
}

@Composable
internal fun NewProjectDialog(projects:List<com.example.data.cloud.SpaceProject>, dismiss:()->Unit,
    create:(String,()->Unit)->Unit) {
    var name by remember { mutableStateOf("") }
    var saving by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf(false) }
    val duplicate = projects.any { it.name.equals(name.trim(),true) }
    AlertDialog(onDismissRequest={ if(!saving) dismiss() }, title={ Text("Nuevo proyecto") },
        text={ Column {
            OutlinedTextField(name,{ if(it.length<=80) { name=it; error=false } },
                singleLine=true, label={Text("Nombre del proyecto")}, enabled=!saving)
            if(duplicate || error) Text(if(duplicate)"Este proyecto ya existe" else "No se pudo guardar el proyecto")
        } },
        confirmButton={ TextButton(enabled=!saving && !duplicate && name.isNotBlank(),onClick={
            saving=true
            create(name.trim()) { saving=false; error=true }
        }) { Text(if(saving)"Guardando…" else "Crear") } },
        dismissButton={ TextButton(enabled=!saving,onClick=dismiss) { Text("Cancelar") } })
}

@Composable
internal fun SpaceLibrary(reminders:List<Reminder>,notes:List<Note>,category:String?,query:String?,
    open:(String)->Unit,edit:(Reminder)->Unit,editNote:(Note)->Unit,toggle:(Reminder)->Unit,
    catalog:Set<String> = emptySet(), projects:List<com.example.data.cloud.SpaceProject> = emptyList(),
    assignments:Map<String,String> = emptyMap(), projectId:String = "",
    selectProject:(String)->Unit = {}, newProject:()->Unit = {}) {
    var section by remember(category){mutableIntStateOf(0)}
    val categories=remember(reminders,notes,catalog){(listOf("General")+catalog+reminders.map{it.category}+notes.map{it.category}).distinct().sorted()}
    val words=normalizeTextForSearch(query.orEmpty()).split(" ").filter{it.isNotBlank()}
    fun matches(text:String):Boolean {
        val normalized=normalizeTextForSearch(text)
        return words.all{it in normalized}
    }
    val searching=query!=null
    val visible=remember(reminders,category,query,section,assignments,projectId){
        reminders.filter { r->
            if(searching) matches("${r.title} ${r.description} ${r.category} ${stamp(r.dateTimeMillis,"dd/MM/yyyy HH:mm EEEE")} ${formatRecurrenceDescriptor(r)} "+if(r.type=="TASK")"tarea" else "recordatorio")
            else category==r.category && section!=2 && r.isCompleted==(section==1) &&
                (projectId.isEmpty() || r.type!="TASK" || assignments[r.cloudId]==projectId)
        }.sortedBy {if(!searching && section==1)-it.dateTimeMillis else it.dateTimeMillis}
    }
    val writings=remember(notes,category,query,section){
        notes.filter { if(searching)matches("${it.category} ${it.title} ${it.content} nota") else it.category==category && section==2 }
    }
    if(!searching && category!=null){
        Row(Modifier.fillMaxWidth().padding(vertical=10.dp).clip(RoundedCornerShape(20.dp)).background(SpaceIce)){
            listOf("Pendientes","Hechas","Notas").forEachIndexed { i,name->
                Box(Modifier.weight(1f).padding(3.dp).clip(RoundedCornerShape(18.dp)).background(if(i==section) Color.White else Color.Transparent)
                    .clickable { section=i }.heightIn(min=43.dp),contentAlignment=Alignment.Center){
                    Text(name,color=if(i==section)SpaceBlue else SpaceSlate,fontSize=13.sp,fontWeight=FontWeight.SemiBold)
                }
            }
        }
    }
    if (!searching && category!=null && section!=2) {
        Row(verticalAlignment=Alignment.CenterVertically) {
            IconButton(onClick=newProject) { Icon(Icons.Outlined.CreateNewFolder,"Nuevo proyecto",tint=SpaceBlue) }
            Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                FilterChip(projectId.isEmpty(),{ selectProject("") },{ Text("Todos") })
                projects.forEach { p ->
                    FilterChip(projectId==p.id,{ selectProject(p.id) },{ Text(p.name) })
                }
            }
        }
    }
    key(category,section,query,projectId) {
        LazyColumn(Modifier.fillMaxSize()) {
            if(!searching && category==null) {
                items(categories){ name->
                    val count=reminders.count{it.category==name && !it.isCompleted}
                    SpaceTile(Icons.Outlined.Folder,name,"$count pendientes · ${notes.count{it.category==name}} notas"){open(name)}
                }
            } else {
                if(writings.isEmpty() && visible.isEmpty()) item {Text(if(searching)"Sin resultados" else "Sin elementos",Modifier.padding(16.dp),SpaceSlate)}
                items(writings){note->
                    val source = if (note.id == -1) "Concept Map" else "Nota"
                    SpaceTile(Icons.Outlined.Description,note.title.ifBlank{note.content.take(60)},"${note.category} · $source"){editNote(note)}
                }
                items(visible){r->
                    Row(verticalAlignment=Alignment.CenterVertically){
                        Box(Modifier.weight(1f)){
                            SpaceTile(if(r.type=="TASK")Icons.Outlined.CheckBox else Icons.Outlined.Notifications,r.title,
                                (projects.find { it.id==assignments[r.cloudId] }?.name ?: r.category)+" · "+stamp(r.dateTimeMillis,"d MMM yyyy · HH:mm")+(if(r.isCompleted)" · Hecha" else "")){edit(r)}
                        }
                        if(r.recurrenceType=="ONCE") IconButton(onClick={toggle(r)}){
                            Icon(if(r.isCompleted)Icons.Default.CheckCircle else Icons.Outlined.RadioButtonUnchecked,
                                if(r.isCompleted)"Reabrir" else "Completar",tint=SpaceBlue)
                        }
                    }
                }
            }
        }
    }
}
