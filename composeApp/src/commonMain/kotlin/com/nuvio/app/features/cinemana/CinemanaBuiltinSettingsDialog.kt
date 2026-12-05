package com.nuvio.app.features.cinemana
import androidx.compose.runtime.*
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.nuvio.app.core.ui.*
import com.nuvio.app.features.addons.AddonRepository
@OptIn(ExperimentalMaterial3Api::class)
@Composable internal fun CinemanaBuiltinSettingsDialog(onDismiss:()->Unit) {
    val ar=LocalLayoutDirection.current==LayoutDirection.Rtl
    fun label(a:String,b:String)=if(ar)a else b
    var value by remember { mutableStateOf(CinemanaBuiltinSettings.options.value) }
    var picker by remember { mutableStateOf("") }
    NuvioModalBottomSheet(sheetState=rememberModalBottomSheetState(skipPartiallyExpanded=true),onDismissRequest=onDismiss) {
        Column(Modifier.padding(24.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
            Text(label("إعدادات سينمانا","Cinemana settings"),style=MaterialTheme.typography.titleLarge)
            listOf("language" to label("لغة المعلومات","Metadata language"),"subtitle" to label("تسمية الترجمات","Subtitle labels"),"quality" to label("الجودة المفضلة","Preferred quality"),"level" to label("مستوى الرقابة","Parental level")).forEach { (key,title) ->
                val selected=when(key){"language"->if(value.language=="ar")"العربية"else "English";"subtitle"->if(value.subtitleMode=="labels")label("تمييز العربية المحسنة","Distinguish enhanced Arabic")else "ISO";"quality"->if(value.quality=="all")label("كل الجودات بترتيب المصدر","All qualities in source order")else value.quality+"p";else->value.level}
                ListItem(headlineContent={Text(title)},supportingContent={Text(selected)},modifier=Modifier.clickable { picker=key })
            }
            ListItem(
                headlineContent = { Text(label("إخفاء ترجمات VTT", "Hide VTT subtitles")) },
                supportingContent = { Text(label("يستبعدها من المشغّل والتنزيلات الجديدة.", "Excludes VTT from playback and new downloads.")) },
                trailingContent = { Switch(checked = value.hideVtt, onCheckedChange = { value = value.copy(hideVtt = it) }) },
            )
            NuvioPrimaryButton(text=label("حفظ","Save"),onClick={CinemanaBuiltinSettings.save(value);AddonRepository.refreshAddon(CINEMANA_MANIFEST,forceRefresh=true);onDismiss()})
        }
    }
    if(picker.isNotBlank()) DialogSurface(onDismissRequest={picker=""},title=label("اختر","Choose")) {
        val choices=when(picker){"language"->listOf("ar","en");"subtitle"->listOf("labels","iso");"quality"->listOf("all","144","240","360","480","720","1080","2160");else->(0..99).map { it.toString() }}
        LazyColumn(Modifier.heightIn(max=420.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
            items(choices) { choice ->
                val selected=when(picker){"language"->value.language;"subtitle"->value.subtitleMode;"quality"->value.quality;else->value.level}
                DialogOption(text=when(choice){"ar"->"العربية";"en"->"English";"all"->label("كل الجودات","All qualities");"labels"->label("تمييز العربية المحسنة","Distinguish enhanced Arabic");"iso"->"ISO";else->choice},selected=selected==choice,onClick={value=when(picker){"language"->value.copy(language=choice);"subtitle"->value.copy(subtitleMode=choice);"quality"->value.copy(quality=choice);else->value.copy(level=choice)};picker=""})
            }
        }
    }
}
