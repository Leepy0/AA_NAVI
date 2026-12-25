package com.leepy0.aanavi.ui

import androidx.activity.compose.BackHandler
import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.leepy0.aanavi.HitRate
import com.leepy0.aanavi.NavFormat
import com.leepy0.aanavi.Place
import com.leepy0.aanavi.PopupKeep
import com.leepy0.aanavi.R
import com.leepy0.aanavi.Suggestion
import com.leepy0.aanavi.shownIcon

enum class Page(val title: String, @DrawableRes val icon: Int = 0, @DrawableRes val iconOn: Int = 0, val back: Page? = null) {
    HOME("추천", R.drawable.ic_go_line, R.drawable.ic_go),
    PLACES("장소", R.drawable.ic_pin_line, R.drawable.ic_pin),
    RECORD("기록", R.drawable.ic_chart, R.drawable.ic_chart),
    SETTINGS("설정", back = HOME),
    TOOLS("시험 도구", back = SETTINGS),
}

/** 차에서 추천이 뜨는 데 필요한 준비 하나. 안 된 것은 첫 화면에 이유와 버튼으로 보여 준다. */
data class SetupItem(
    val name: String,
    @DrawableRes val icon: Int,
    val ok: Boolean,
    val status: String,
    val problem: String,
    val why: String,
    val action: String,
    /** 없어도 추천은 뜨는 것이면 첫 화면에서 미룰 수 있다. */
    val onLater: (() -> Unit)? = null,
    val later: Boolean = false,
    val onClick: () -> Unit,
)

data class PlaceRow(val place: Place, val detail: String)

data class DriveRow(val place: Place, val detail: String)

/** @param replay 지난 주행을 되돌려 계산한 적중률, [popup] 실제로 띄운 팝업의 적중률 */
data class Record(val replay: HitRate, val popup: HitRate, val recent: List<DriveRow>)

data class UiState(
    val setup: List<SetupItem> = emptyList(),
    val suggestions: List<Suggestion> = emptyList(),
    val places: List<PlaceRow> = emptyList(),
    val hidden: List<PlaceRow> = emptyList(),
    /** null이면 계산 중 */
    val record: Result<Record>? = null,
    val timing: String = "",
    val log: String = "",
    val format: NavFormat = NavFormat.COORD,
    val popupDirect: Boolean = true,
    val popupKeep: PopupKeep = PopupKeep.HALF_MINUTE,
    val overlay: Boolean = false,
    val version: String = "",
    /** 첫 화면에 보여 줄 업데이트. 없으면 null */
    val update: UpdateNotice? = null,
    /** 끝나기를 기다리는 일 */
    val busy: Busy? = null,
    /** 장소를 추가하지 못한 이유 */
    val note: String? = null,
)

/** 업데이트가 있거나, 받는 중이거나, 적용을 기다린다는 알림. [action]이 없으면 누를 일이 없다. */
data class UpdateNotice(val title: String, val detail: String, val action: String? = null, val progress: Float? = null)

enum class Busy { LOCATING, SEARCHING }

/** 한 번 묻고 답을 받는 대화상자 */
sealed interface Ask {
    class Choose(val title: String, val options: List<Pair<String, Int?>>, val current: Int = -1, val onPick: (Int) -> Unit) : Ask
    class Name(val title: String, val initial: String, val detail: String? = null, val onSave: (String) -> Unit) : Ask
    class Confirm(val title: String, val message: String, val action: String, val cancel: String = "취소", val danger: Boolean = false, val onConfirm: () -> Unit) : Ask
}

interface AppActions {
    fun guide(p: Place)
    fun search(text: String)
    fun addHere()
    fun addOnMap()
    fun move(p: Place)
    fun searchOnMap(text: String)
    fun hereOnMap()
    fun rename(p: Place)
    fun pickIcon(p: Place)
    fun toggleHidden(p: Place)
    fun remove(p: Place)
    fun exportBackup()
    fun importBackup()
    fun privacy()
    fun update()
    fun testPopup()
    fun rehearse()
    fun setFormat(f: NavFormat)
    fun setPopupDirect(on: Boolean)
    fun setPopupKeep(keep: PopupKeep)
    fun overlaySettings()
    fun clearLog()
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppScreen(
    state: UiState, actions: AppActions, ask: Ask?, onAskDone: () -> Unit, start: Page = Page.HOME,
    pick: MapPick? = null, onPickDone: () -> Unit = {},
) {
    var page by rememberSaveable { mutableStateOf(start) }
    val back = page.back ?: Page.HOME.takeIf { page != Page.HOME }
    BackHandler(enabled = back != null) { back?.let { page = it } }
    // 가로로 돌리면 세로가 좁으므로 아래 메뉴를 왼쪽으로 옮긴다.
    val wide = LocalConfiguration.current.screenWidthDp >= 600
    // 지도가 덮고 있는 동안 화면 읽기가 아래 화면을 읽지 않게 한다.
    Scaffold(
        if (pick == null) Modifier else Modifier.clearAndSetSemantics {},
        topBar = {
            TopAppBar(
                title = { Text(if (page == Page.HOME) "AA 내비" else page.title, fontWeight = FontWeight.Bold) },
                navigationIcon = {
                    page.back?.let { to -> IconButton({ page = to }) { Icon(painterResource(R.drawable.ic_back), "뒤로") } }
                },
                actions = {
                    if (page.back == null) IconButton({ page = Page.SETTINGS }) { Icon(painterResource(R.drawable.ic_settings), "설정") }
                },
            )
        },
        bottomBar = {
            if (page.back == null && !wide) NavigationBar {
                Page.entries.filter { it.back == null }.forEach { p ->
                    NavigationBarItem(
                        selected = p == page,
                        onClick = { page = p },
                        icon = { Icon(painterResource(if (p == page) p.iconOn else p.icon), null) },
                        label = { Text(p.title) },
                    )
                }
            }
        },
    ) { inner ->
        // 화면을 옮기면 맨 위부터 보이게 스크롤을 화면마다 따로 둔다.
        androidx.compose.runtime.key(page) {
            Row(Modifier.fillMaxSize().padding(inner).consumeWindowInsets(inner)) {
                if (wide && page.back == null) NavigationRail {
                    Page.entries.filter { it.back == null }.forEach { p ->
                        NavigationRailItem(
                            selected = p == page,
                            onClick = { page = p },
                            icon = { Icon(painterResource(if (p == page) p.iconOn else p.icon), null) },
                            label = { Text(p.title) },
                        )
                    }
                }
                Column(
                    // 넓은 화면에서는 줄이 너무 길어지지 않게 한다.
                    Modifier.weight(1f).imePadding().verticalScroll(rememberScrollState())
                        .widthIn(max = 640.dp).padding(start = 16.dp, end = 16.dp, bottom = 24.dp),
                ) {
                    when (page) {
                        Page.HOME -> Home(state, actions, toPlaces = { page = Page.PLACES })
                        Page.PLACES -> Places(state, actions, pickClosed = pick == null)
                        Page.RECORD -> Records(state)
                        Page.SETTINGS -> Settings(state, actions, toTools = { page = Page.TOOLS })
                        Page.TOOLS -> Tools(state, actions)
                    }
                }
            }
        }
    }
    pick?.let { MapPicker(it, state, actions, onPickDone) }
    ask?.let { AskDialog(it, onAskDone) }
}

@Composable
private fun Home(state: UiState, actions: AppActions, toPlaces: () -> Unit) {
    val problem = state.setup.firstOrNull { !it.ok && !it.later }
    if (problem != null) Problem(problem)
    else Row(Modifier.padding(start = 4.dp, bottom = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(painterResource(R.drawable.ic_ok), null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.width(8.dp))
        Text("차에 타면 추천이 자동으로 뜹니다", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    state.update?.let { Update(it, actions::update) }
    val first = state.suggestions.firstOrNull()
    if (first == null) {
        val none = state.places.isEmpty()
        Panel {
            Column(Modifier.padding(20.dp)) {
                Text(if (none) "아직 저장한 곳이 없습니다" else "지금 추천할 다른 곳이 없습니다", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                Muted(if (none) "집과 회사처럼 자주 가는 곳을 추가하면 차에서 추천합니다" else "저장한 곳이 모두 이 근처입니다", Modifier.padding(top = 4.dp, bottom = 20.dp))
                BigButton("장소 추가", R.drawable.ic_add_pin, onClick = toPlaces)
            }
        }
        return
    }
    Panel {
        Column(Modifier.padding(20.dp)) {
            Text("지금 갈 만한 곳", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
            Text(first.place.name, Modifier.padding(top = 4.dp), style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold)
            Muted(first.reason, Modifier.padding(top = 4.dp, bottom = 20.dp))
            BigButton("네이버 지도로 안내", R.drawable.ic_go) { actions.guide(first.place) }
        }
    }
    val rest = state.suggestions.drop(1)
    if (rest.isNotEmpty()) {
        Section("다음 추천")
        Rows(rest) { s ->
            Item(s.place.shownIcon.res, s.place.name, s.reason, onClick = { actions.guide(s.place) }, clickLabel = "네이버 지도로 안내") {
                Icon(painterResource(R.drawable.ic_go_line), null, Modifier.padding(12.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun Problem(item: SetupItem) = Surface(
    Modifier.fillMaxWidth().padding(bottom = 16.dp),
    shape = MaterialTheme.shapes.medium,
    color = MaterialTheme.colorScheme.tertiaryContainer,
    contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
) {
    Column(Modifier.padding(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(painterResource(R.drawable.ic_warning), null)
            Spacer(Modifier.width(8.dp))
            Text(item.problem, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        }
        Text(item.why, Modifier.padding(top = 4.dp, bottom = 12.dp), style = MaterialTheme.typography.bodyMedium)
        Button(
            item.onClick,
            Modifier.fillMaxWidth().heightIn(min = 48.dp),
            colors = ButtonDefaults.buttonColors(MaterialTheme.colorScheme.tertiary, MaterialTheme.colorScheme.onTertiary),
        ) { Text(item.action) }
        item.onLater?.let {
            TextButton(it, Modifier.fillMaxWidth(), colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onTertiaryContainer)) { Text("나중에") }
        }
    }
}

@Composable
private fun Update(notice: UpdateNotice, onClick: () -> Unit) = Surface(
    Modifier.fillMaxWidth().padding(bottom = 16.dp),
    shape = MaterialTheme.shapes.medium,
    color = MaterialTheme.colorScheme.secondaryContainer,
    contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
) {
    Column(Modifier.padding(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(painterResource(R.drawable.ic_update), null)
            Spacer(Modifier.width(8.dp))
            Text(notice.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        }
        Text(notice.detail, Modifier.padding(top = 4.dp), style = MaterialTheme.typography.bodyMedium)
        notice.progress?.let {
            LinearProgressIndicator({ it }, Modifier.fillMaxWidth().padding(top = 12.dp).height(8.dp), drawStopIndicator = {})
        }
        notice.action?.let {
            Button(onClick, Modifier.fillMaxWidth().padding(top = 12.dp).heightIn(min = 48.dp)) { Text(it) }
        }
    }
}

@Composable
private fun Places(state: UiState, actions: AppActions, pickClosed: Boolean) {
    // 장소가 추가되면 비우고, 실패하면 고쳐서 다시 찾을 수 있게 남긴다.
    var query by rememberSaveable(state.places.size + state.hidden.size) { mutableStateOf("") }
    SearchField(query, { query = it }, state.busy == Busy.SEARCHING, actions::search, Modifier.padding(bottom = 12.dp))
    FilledTonalButton(actions::addHere, Modifier.fillMaxWidth().heightIn(min = 48.dp), enabled = state.busy == null) {
        val locating = state.busy == Busy.LOCATING
        if (locating) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
        else Icon(painterResource(R.drawable.ic_here), null, Modifier.size(20.dp))
        Spacer(Modifier.width(8.dp))
        Text(if (locating) "위치 찾는 중…" else "현재 위치")
    }
    FilledTonalButton(actions::addOnMap, Modifier.fillMaxWidth().padding(top = 8.dp).heightIn(min = 48.dp), enabled = state.busy == null) {
        Icon(painterResource(R.drawable.ic_add_pin), null, Modifier.size(20.dp))
        Spacer(Modifier.width(8.dp))
        Text("지도에서 고르기")
    }
    if (pickClosed) state.note?.let { Note(it, Modifier.padding(start = 4.dp, top = 12.dp)) }
    Section("추천하는 곳")
    if (state.places.isEmpty()) Panel { Muted("저장한 곳이 없습니다. 같은 자리에 세 번 주차하면 앱이 알아서 저장합니다.", Modifier.padding(16.dp)) }
    else Rows(state.places) { PlaceItem(it, actions) }
    if (state.hidden.isNotEmpty()) {
        Section("추천에서 뺀 곳")
        Rows(state.hidden) { PlaceItem(it, actions) }
    }
}

@Composable
private fun PlaceItem(row: PlaceRow, actions: AppActions) {
    val p = row.place
    var open by remember { mutableStateOf(false) }
    Item(p.shownIcon.res, p.name, row.detail, quiet = p.hidden, onClick = { open = true }, clickLabel = "관리") {
        Box {
            IconButton({ open = true }) { Icon(painterResource(R.drawable.ic_more), "${p.name} 관리") }
            DropdownMenu(open, { open = false }) {
                @Composable
                fun entry(text: String, color: Color = Color.Unspecified, action: (Place) -> Unit) =
                    DropdownMenuItem({ Text(text, color = color) }, { open = false; action(p) })
                entry("네이버 지도로 안내", action = actions::guide)
                entry("이름 바꾸기", action = actions::rename)
                entry("위치 바꾸기", action = actions::move)
                entry("아이콘 바꾸기", action = actions::pickIcon)
                entry(if (p.hidden) "다시 추천하기" else "추천에서 빼기", action = actions::toggleHidden)
                // 앱이 찾아 넣은 곳은 지워도 다음 주차 때 다시 생기므로 빼기만 할 수 있다.
                if (!p.auto) {
                    HorizontalDivider()
                    entry("삭제", MaterialTheme.colorScheme.error, actions::remove)
                }
            }
        }
    }
}

@Composable
private fun Records(state: UiState) {
    val record = state.record
    when {
        record == null -> Panel { Muted("계산 중…", Modifier.padding(20.dp)) }
        record.isFailure -> Panel { Muted("기록을 계산하지 못했습니다. 앱을 다시 열어 보고, 계속되면 설정의 시험 도구에 있는 기록을 알려 주세요.", Modifier.padding(20.dp)) }
        else -> RecordContent(record.getOrThrow())
    }
}

@Composable
private fun RecordContent(r: Record) {
    if (r.replay.drives == 0) {
        Panel {
            Column(Modifier.padding(20.dp)) {
                Text("아직 주행 기록이 없습니다", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                Muted("차에서 목적지를 고르거나, 저장한 곳에 도착하면 쌓입니다. 쌓일수록 추천이 정확해집니다.", Modifier.padding(top = 4.dp))
            }
        }
        return
    }
    Panel {
        Column(Modifier.padding(20.dp)) {
            Text("첫 번째 추천이 맞은 비율", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
            Text("${r.replay.top1 * 100 / r.replay.drives}%", Modifier.padding(top = 8.dp), style = MaterialTheme.typography.displayMedium, fontWeight = FontWeight.Bold)
            LinearProgressIndicator(
                { r.replay.top1.toFloat() / r.replay.drives },
                Modifier.fillMaxWidth().padding(vertical = 12.dp).height(8.dp),
                trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                drawStopIndicator = {},
            )
            Muted("지난 주행 ${r.replay.drives}번 중 ${r.replay.top1}번 맞음")
            Muted("추천 3곳 안에 있던 주행은 ${r.replay.top3}번", Modifier.padding(top = 4.dp))
            if (r.popup.drives > 0) Muted("차에 실제로 띄운 팝업은 ${r.popup.drives}번 중 ${r.popup.top1}번 맞음", Modifier.padding(top = 4.dp))
        }
    }
    Section("최근 주행")
    Rows(r.recent) { Item(it.place.shownIcon.res, it.place.name, it.detail) }
}

@Composable
private fun Settings(state: UiState, actions: AppActions, toTools: () -> Unit) {
    Section("차 연결", first = true)
    Rows(state.setup) { Item(if (it.ok) it.icon else R.drawable.ic_warning, it.name, it.status, warn = !it.ok, onClick = it.onClick) { Chevron() } }
    Section("내 기록")
    Panel {
        Item(R.drawable.ic_upload, "기록 내보내기", "장소와 주행 기록을 파일로 저장", quiet = true, onClick = actions::exportBackup) { Chevron() }
        Line()
        Item(R.drawable.ic_download, "기록 가져오기", "내보낸 파일로 되돌리기", quiet = true, onClick = actions::importBackup) { Chevron() }
    }
    Section("앱 정보")
    Panel {
        Item(R.drawable.ic_shield, "개인정보", "주행 기록은 이 휴대폰에만 저장", quiet = true, onClick = actions::privacy) { Chevron() }
        Line()
        Item(R.drawable.ic_update, "업데이트 확인", "현재 버전 ${state.version}", quiet = true, onClick = actions::update) { Chevron() }
        Line()
        Item(R.drawable.ic_tools, "시험 도구", "안내 방식, 연결 흉내, 상세 기록", quiet = true, onClick = toTools) { Chevron() }
    }
}

@Composable
private fun Tools(state: UiState, actions: AppActions) {
    Section("차에서 안내를 요청하는 방식", first = true)
    Muted("네이버 지도가 바로 안내를 시작하지 않을 때 바꿔 보세요. 팝업과 차 화면이 다음부터 이 방식을 씁니다.", Modifier.padding(start = 4.dp, bottom = 8.dp))
    Panel {
        NavFormat.entries.forEach { f -> Choice(f.label, f == state.format) { actions.setFormat(f) } }
        Line()
        Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("팝업에서 바로 요청", style = MaterialTheme.typography.bodyLarge)
                Muted("팝업을 눌러도 반응이 없으면 끄세요")
            }
            Switch(state.popupDirect, actions::setPopupDirect)
        }
    }
    if (state.format.viaPhone && !state.overlay) {
        Muted("방식 4는 '다른 앱 위에 표시'를 허용해야 합니다.", Modifier.padding(start = 4.dp, top = 12.dp, bottom = 8.dp))
        ToolButton("다른 앱 위에 표시 설정 열기", actions::overlaySettings)
    }
    Section("차 화면 팝업을 다시 띄우는 시간")
    Muted("Android Auto는 팝업을 잠깐만 보여 줍니다. 누르거나 닫기 전까지 7초마다 다시 띄웁니다.", Modifier.padding(start = 4.dp, bottom = 8.dp))
    Panel { PopupKeep.entries.forEach { k -> Choice(k.label, k == state.popupKeep) { actions.setPopupKeep(k) } } }
    Section("시험")
    ToolButton("차 화면에 추천 팝업 띄우기", actions::testPopup)
    ToolButton("차 없이 연결 흉내 내기 (5초 뒤)", actions::rehearse)
    Section("마지막으로 잰 반응 시간")
    Panel { Muted(state.timing, Modifier.padding(16.dp)) }
    Section("상세 기록")
    ToolButton("상세 기록 지우기", actions::clearLog)
    Panel {
        SelectionContainer(Modifier.padding(16.dp)) {
            Text(
                state.log.ifBlank { "기록이 없습니다" },
                style = MaterialTheme.typography.bodySmall,
                fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** 여럿 중 하나를 고르는 줄 */
@Composable
private fun Choice(label: String, selected: Boolean, onPick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(role = Role.RadioButton, onClick = onPick).heightIn(min = 56.dp).padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected, onPick)
        Text(label, style = MaterialTheme.typography.bodyLarge)
    }
}

@Composable
private fun AskDialog(ask: Ask, done: () -> Unit) {
    @Composable
    fun cancel(text: String = "취소") = TextButton(done) { Text(text) }
    when (ask) {
        is Ask.Choose -> AlertDialog(
            onDismissRequest = done,
            confirmButton = { cancel() },
            title = { Text(ask.title) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    ask.options.forEachIndexed { i, (label, icon) ->
                        Row(
                            Modifier.fillMaxWidth().selectable(i == ask.current) { done(); ask.onPick(i) }.heightIn(min = 48.dp).padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (icon != null) {
                                Icon(painterResource(icon), null)
                                Spacer(Modifier.width(16.dp))
                            }
                            Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
                            if (i == ask.current) Icon(painterResource(R.drawable.ic_ok), null, tint = MaterialTheme.colorScheme.primary)
                        }
                    }
                }
            },
        )
        is Ask.Name -> {
            val focus = remember(ask) { FocusRequester() }
            LaunchedEffect(ask) { focus.requestFocus() }
            // 새 이름을 바로 칠 수 있게 원래 이름을 모두 골라 둔다.
            var name by remember(ask) { mutableStateOf(TextFieldValue(ask.initial, TextRange(0, ask.initial.length))) }
            val save = { done(); ask.onSave(name.text) }
            AlertDialog(
                onDismissRequest = done,
                confirmButton = { TextButton(save, enabled = name.text.isNotBlank()) { Text("저장") } },
                dismissButton = { cancel() },
                title = { Text(ask.title) },
                text = {
                    Column {
                        ask.detail?.let { Text(it, Modifier.padding(bottom = 16.dp)) }
                        OutlinedTextField(
                            name, { name = it },
                            Modifier.fillMaxWidth().focusRequester(focus),
                            placeholder = { Text("예: 집, 회사") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                            keyboardActions = KeyboardActions(onDone = { if (name.text.isNotBlank()) save() }),
                        )
                    }
                },
            )
        }
        is Ask.Confirm -> AlertDialog(
            onDismissRequest = done,
            confirmButton = {
                TextButton(
                    { done(); ask.onConfirm() },
                    colors = if (ask.danger) ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error) else ButtonDefaults.textButtonColors(),
                ) { Text(ask.action) }
            },
            dismissButton = { cancel(ask.cancel) },
            title = { Text(ask.title) },
            text = { Text(ask.message, Modifier.verticalScroll(rememberScrollState())) },
        )
    }
}

// 아래는 여러 화면이 같이 쓰는 조각

@Composable
internal fun SearchField(query: String, onChange: (String) -> Unit, searching: Boolean, onSearch: (String) -> Unit, modifier: Modifier = Modifier) {
    val keyboard = LocalSoftwareKeyboardController.current
    val search = {
        if (query.isNotBlank()) {
            keyboard?.hide()
            onSearch(query.trim())
        }
    }
    OutlinedTextField(
        query, onChange,
        modifier.fillMaxWidth(),
        placeholder = { Text("주소나 장소 이름") },
        trailingIcon = {
            if (searching) CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 3.dp)
            else IconButton(search) { Icon(painterResource(R.drawable.ic_search), "검색") }
        },
        singleLine = true,
        shape = CircleShape,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { search() }),
    )
}

/** 다시 해 봐야 하는 이유 */
@Composable
internal fun Note(text: String, modifier: Modifier = Modifier) =
    Row(modifier.semantics { liveRegion = LiveRegionMode.Polite }, verticalAlignment = Alignment.CenterVertically) {
        Icon(painterResource(R.drawable.ic_warning), null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.error)
        Spacer(Modifier.width(8.dp))
        Text(text, style = MaterialTheme.typography.bodyMedium)
    }

@Composable
private fun Panel(content: @Composable ColumnScope.() -> Unit) = Surface(
    Modifier.fillMaxWidth(),
    shape = MaterialTheme.shapes.medium,
    color = MaterialTheme.colorScheme.surfaceContainerLowest,
) { Column(content = content) }

@Composable
private fun <T> Rows(items: List<T>, row: @Composable (T) -> Unit) = Panel {
    items.forEachIndexed { i, item ->
        if (i > 0) Line()
        row(item)
    }
}

@Composable
private fun Line() = HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

@Composable
private fun Section(title: String, first: Boolean = false) = Text(
    title,
    Modifier.padding(start = 4.dp, top = if (first) 0.dp else 24.dp, bottom = 8.dp).semantics { heading() },
    style = MaterialTheme.typography.titleSmall,
    color = MaterialTheme.colorScheme.onSurfaceVariant,
)

@Composable
internal fun Muted(text: String, modifier: Modifier = Modifier) =
    Text(text, modifier, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
private fun Item(
    @DrawableRes icon: Int,
    title: String,
    detail: String,
    quiet: Boolean = false,
    warn: Boolean = false,
    onClick: (() -> Unit)? = null,
    clickLabel: String? = null,
    trailing: @Composable () -> Unit = {},
) {
    val colors = MaterialTheme.colorScheme
    val (back, front) = when {
        warn -> colors.tertiaryContainer to colors.onTertiaryContainer
        quiet -> colors.surfaceContainerHighest to colors.onSurfaceVariant
        else -> colors.primaryContainer to colors.onPrimaryContainer
    }
    Row(
        Modifier.fillMaxWidth()
            .then(if (onClick != null) Modifier.clickable(onClickLabel = clickLabel, onClick = onClick) else Modifier)
            .heightIn(min = 72.dp)
            .padding(start = 16.dp, top = 8.dp, end = 8.dp, bottom = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(44.dp).clip(CircleShape).background(back), Alignment.Center) { Icon(painterResource(icon), null, tint = front) }
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Muted(detail)
        }
        trailing()
    }
}

@Composable
private fun Chevron() = Icon(painterResource(R.drawable.ic_next), null, Modifier.padding(end = 8.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
internal fun BigButton(text: String, @DrawableRes icon: Int, enabled: Boolean = true, onClick: () -> Unit) = Button(
    onClick,
    Modifier.fillMaxWidth().heightIn(min = 56.dp),
    enabled,
    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
) {
    Icon(painterResource(icon), null, Modifier.size(20.dp))
    Spacer(Modifier.width(8.dp))
    Text(text, style = MaterialTheme.typography.titleMedium)
}

@Composable
private fun ToolButton(text: String, onClick: () -> Unit) =
    FilledTonalButton(onClick, Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(bottom = 8.dp)) { Text(text, textAlign = TextAlign.Center) }
