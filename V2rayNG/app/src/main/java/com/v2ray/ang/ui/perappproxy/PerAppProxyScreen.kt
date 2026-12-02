package com.v2ray.ang.ui.perappproxy

import android.content.res.Configuration
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.v2ray.ang.R
import com.v2ray.ang.ui.base.BaseScreen
import com.v2ray.ang.ui.components.AppBackHandler
import com.v2ray.ang.ui.components.AppDivider
import com.v2ray.ang.ui.components.AppDropdownMenuItems
import com.v2ray.ang.ui.components.AppListItem
import com.v2ray.ang.ui.components.AppSearchState
import com.v2ray.ang.ui.components.AppTheme
import com.v2ray.ang.ui.components.AppTopBar
import com.v2ray.ang.ui.components.ItemDivider
import com.v2ray.ang.ui.components.NavigationBarsBottomPadding
import com.v2ray.ang.ui.components.ObserveQuery
import com.v2ray.ang.ui.components.rememberSearchFieldController
import com.v2ray.ang.ui.components.verticalScrollbar
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

private val HeaderHorizontalPad = 16.dp
private val HeaderVerticalPad = 8.dp
private val HeaderSwitchGap = 16.dp
private val SwitchLabelGap = 8.dp
private val SwitchRowVerticalPad = 4.dp
private val EmptyStatePad = 24.dp

/** Accessibility minimum */
private val MinTouchTarget = 48.dp

/** Two switches share one row here */
private const val HeaderSwitchScale = 0.65f

private const val RowContentType = "per_app_proxy_row"
private const val HeaderSwitchMaxLines = 2

@Immutable
private data class PerAppProxyMenuState(val visibleQuery: String?, val isClosing: Boolean)

private fun PerAppProxyUiState.menuState() = PerAppProxyMenuState(
    appliedQuery.takeIf { canMutateVisible },
    isClosing
)

@Composable
fun PerAppProxyScreen(viewModel: PerAppProxyViewModel) {
    val loadingHolder = viewModel.isLoading.collectAsStateWithLifecycle()
    val enabledHolder = remember(viewModel) {
        viewModel.uiState.map { it.perAppProxyEnabled }.distinctUntilChanged()
    }.collectAsStateWithLifecycle(initialValue = viewModel.uiState.value.perAppProxyEnabled)
    val bypassHolder = remember(viewModel) {
        viewModel.uiState.map { it.bypassMode }.distinctUntilChanged()
    }.collectAsStateWithLifecycle(initialValue = viewModel.uiState.value.bypassMode)
    val appsHolder = remember(viewModel) {
        viewModel.uiState.map { it.apps }.distinctUntilChanged()
    }.collectAsStateWithLifecycle(initialValue = viewModel.uiState.value.apps)
    val selectedHolder = remember(viewModel) {
        viewModel.uiState.map { it.selected }.distinctUntilChanged()
    }.collectAsStateWithLifecycle(initialValue = viewModel.uiState.value.selected)
    val emptyResultHolder = remember(viewModel) {
        viewModel.uiState.map { it.isEmptyResult }.distinctUntilChanged()
    }.collectAsStateWithLifecycle(initialValue = viewModel.uiState.value.isEmptyResult)

    val onAction = remember(viewModel) { viewModel::onAction }
    val initialQuery = ""
    val initialSearchActive = false
    val search = rememberSearchFieldController(
        initialQuery = initialQuery,
        initialActive = initialSearchActive
    )
    val openSearch = remember(search, onAction) {
        { search.open { onAction(PerAppProxyAction.SearchOpen) } }
    }
    val closeSearch = remember(search, onAction) {
        { search.close { onAction(PerAppProxyAction.SearchClose) } }
    }
    val onBack = remember(search, closeSearch, onAction) {
        { if (search.isActive) closeSearch() else onAction(PerAppProxyAction.Back) }
    }
    LaunchedEffect(search, onAction) {
        onAction(if (search.isActive) PerAppProxyAction.SearchOpen else PerAppProxyAction.SearchClose)
    }
    search.ObserveQuery { onAction(PerAppProxyAction.QueryChanged(it)) }
    val dialogs = remember { PerAppProxyDialogHost() }

    // every consumer reads exactly one field, through derivedStateOf on its own side.
    val loadingProvider = remember(loadingHolder) { { loadingHolder.value } }
    val searchActiveProvider = remember(search) { { search.isActive } }
    val enabledProvider = remember(enabledHolder) { { enabledHolder.value } }
    val bypassProvider = remember(bypassHolder) { { bypassHolder.value } }
    val appsProvider = remember(appsHolder) { { appsHolder.value } }
    val selectedProvider = remember(selectedHolder) { { selectedHolder.value } }
    val emptyResultProvider = remember(emptyResultHolder) { { emptyResultHolder.value } }

    AppBackHandler(onBack = {
        onBack()
        false
    })

    BaseScreen(
        viewModel = viewModel,
        topBar = {
            val menuState by remember(viewModel) {
                viewModel.uiState.map { it.menuState() }.distinctUntilChanged()
            }.collectAsStateWithLifecycle(initialValue = viewModel.uiState.value.menuState())
            PerAppProxyTopBar(
                isLoadingProvider = loadingProvider,
                searchActiveProvider = searchActiveProvider,
                searchInput = search.input,
                menuState = menuState,
                onSearchOpen = openSearch,
                onSearchClose = closeSearch,
                onAction = onAction
            )
        }
    ) { state, action ->
        Column(modifier = Modifier.fillMaxSize()) {
            PerAppProxyHeader(
                enabledProvider = enabledProvider,
                bypassProvider = bypassProvider,
                onAction = action,
                onInfoClick = dialogs.showInfo,
                isClosing = state.isClosing
            )
            AppDivider()
            PerAppProxyList(
                appsProvider = appsProvider,
                selectedProvider = selectedProvider,
                emptyResultProvider = emptyResultProvider,
                onAction = action,
                isClosing = state.isClosing
            )
        }
        PerAppProxyDialogs(dialog = dialogs.current, onDismiss = dialogs.dismiss)
    }
}

@Composable
private fun PerAppProxyTopBar(
    isLoadingProvider: () -> Boolean,
    searchActiveProvider: () -> Boolean,
    searchInput: TextFieldState,
    menuState: PerAppProxyMenuState,
    onSearchOpen: () -> Unit,
    onSearchClose: () -> Unit,
    onAction: (PerAppProxyAction) -> Unit,
    modifier: Modifier = Modifier
) {
    var showMenu by remember { mutableStateOf(false) }

    val isLoading by remember(isLoadingProvider) { derivedStateOf(isLoadingProvider) }
    val searchActive by remember(searchActiveProvider) { derivedStateOf(searchActiveProvider) }

    AppTopBar(
        title = stringResource(R.string.per_app_proxy_settings),
        onBackClick = { onAction(PerAppProxyAction.Back) },
        modifier = modifier,
        isLoading = isLoading,
        searchState = if (searchActive) {
            AppSearchState(
                isActive = true,
                state = searchInput,
                placeholder = stringResource(R.string.menu_item_search)
            )
        } else {
            null
        },
        onSearchClose = onSearchClose,
        actions = {
            if (!searchActive) {
                IconButton(onClick = onSearchOpen, enabled = !menuState.isClosing) {
                    Icon(
                        painter = painterResource(R.drawable.ic_search_24dp),
                        contentDescription = stringResource(R.string.acc_search)
                    )
                }
            }
            Box {
                IconButton(onClick = { showMenu = true }, enabled = !menuState.isClosing) {
                    Icon(
                        painter = painterResource(R.drawable.ic_more_vert_24dp),
                        contentDescription = stringResource(R.string.acc_more)
                    )
                }
                DropdownMenu(
                    expanded = showMenu && !menuState.isClosing,
                    onDismissRequest = { showMenu = false },
                    containerColor = MaterialTheme.colorScheme.surface
                ) {
                    AppDropdownMenuItems(
                        items = PerAppProxyMenu.entries,
                        labelRes = { it.labelRes },
                        onSelected = { menu ->
                            showMenu = false
                            val liveQuery = if (searchActive) searchInput.text.toString() else ""
                            if (!menu.usesVisibleRows || menuState.visibleQuery == liveQuery) onAction(menu.action)
                        },
                        enabled = { !it.usesVisibleRows || menuState.visibleQuery != null }
                    )
                }
            }
        }
    )
}

@Composable
private fun PerAppProxyHeader(
    enabledProvider: () -> Boolean,
    bypassProvider: () -> Boolean,
    onAction: (PerAppProxyAction) -> Unit,
    onInfoClick: () -> Unit,
    modifier: Modifier = Modifier,
    isClosing: Boolean = false
) {
    val enabled by remember(enabledProvider) { derivedStateOf(enabledProvider) }
    val bypassMode by remember(bypassProvider) { derivedStateOf(bypassProvider) }

    // Kept out of the composition body.
    val onEnabledChange = remember(onAction) {
        { value: Boolean -> onAction(PerAppProxyAction.PerAppProxyChanged(value)) }
    }
    val onBypassChange = remember(onAction) {
        { value: Boolean -> onAction(PerAppProxyAction.BypassModeChanged(value)) }
    }

    Surface(
        modifier = modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.surface
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = HeaderHorizontalPad, vertical = HeaderVerticalPad),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceEvenly
        ) {
            HeaderSwitch(
                label = stringResource(R.string.per_app_proxy_settings_enable),
                checked = enabled,
                onCheckedChange = onEnabledChange,
                modifier = Modifier.weight(1f),
                enabled = !isClosing
            )
            Spacer(modifier = Modifier.width(HeaderSwitchGap))
            HeaderSwitch(
                label = stringResource(R.string.switch_bypass_apps_mode),
                checked = bypassMode,
                onCheckedChange = onBypassChange,
                modifier = Modifier.weight(1f),
                enabled = !isClosing
            )
            IconButton(onClick = onInfoClick, enabled = !isClosing) {
                Icon(
                    painter = painterResource(R.drawable.ic_about_24dp),
                    contentDescription = stringResource(R.string.acc_per_app_proxy_information),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun HeaderSwitch(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true
) {
    Row(
        modifier = modifier
            .heightIn(min = MinTouchTarget)
            .toggleable(value = checked, enabled = enabled, onValueChange = onCheckedChange, role = Role.Switch)
            .padding(vertical = SwitchRowVerticalPad),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = HeaderSwitchMaxLines,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        Spacer(modifier = Modifier.width(SwitchLabelGap))
        Switch(
            checked = checked,
            onCheckedChange = null,
            enabled = enabled,
            modifier = Modifier.scale(HeaderSwitchScale),
            colors = SwitchDefaults.colors(
                checkedThumbColor = MaterialTheme.colorScheme.onSecondary,
                checkedTrackColor = MaterialTheme.colorScheme.secondary
            )
        )
    }
}

@Composable
private fun PerAppProxyList(
    appsProvider: () -> List<ProxyAppRow>,
    selectedProvider: () -> Set<String>,
    emptyResultProvider: () -> Boolean,
    onAction: (PerAppProxyAction) -> Unit,
    modifier: Modifier = Modifier,
    isClosing: Boolean = false
) {
    val listState = rememberLazyListState()
    val onToggle = remember(onAction) {
        { packageName: String -> onAction(PerAppProxyAction.ToggleApp(packageName)) }
    }
    val isEmptyResult by remember(emptyResultProvider) { derivedStateOf(emptyResultProvider) }
    val apps by remember(appsProvider) { derivedStateOf(appsProvider) }

    if (isEmptyResult) {
        Box(
            modifier = modifier
                .fillMaxSize()
                .padding(EmptyStatePad),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = stringResource(R.string.toast_none_data),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
        }
        return
    }

    LazyColumn(
        state = listState,
        modifier = modifier
            .fillMaxSize()
            .verticalScrollbar(listState),
        contentPadding = NavigationBarsBottomPadding()
    ) {
        items(
            items = apps,
            key = { it.packageName },
            contentType = { RowContentType }
        ) { appRow ->
            PerAppProxyRow(
                appRow = appRow,
                selectedProvider = selectedProvider,
                onToggle = onToggle,
                enabled = !isClosing
            )
            ItemDivider()
        }
    }
}

@Composable
private fun PerAppProxyRow(
    appRow: ProxyAppRow,
    selectedProvider: () -> Set<String>,
    onToggle: (String) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true
) {
    val packageName = appRow.packageName
    val checked by remember(packageName, selectedProvider) {
        derivedStateOf { packageName in selectedProvider() }
    }
    val onCheckedChange = remember(packageName, onToggle) {
        { _: Boolean -> onToggle(packageName) }
    }

    AppListItem(
        appName = appRow.appName,
        packageName = packageName,
        checked = checked,
        onCheckedChange = onCheckedChange,
        modifier = modifier,
        enabled = enabled
    )
}

// ===== previews =====

@Preview(showBackground = true)
@Preview(showBackground = true, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun PerAppProxyTopBarSearchPreview() = AppTheme {
    PerAppProxyTopBar(
        isLoadingProvider = { false },
        searchActiveProvider = { true },
        searchInput = rememberTextFieldState(initialText = "v2ray"),
        menuState = PerAppProxyMenuState(visibleQuery = "v2ray", isClosing = false),
        onSearchOpen = {},
        onSearchClose = {},
        onAction = {}
    )
}

@Preview(showBackground = true)
@Preview(showBackground = true, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun PerAppProxyContentPreview() {
    val rows = listOf(
        ProxyAppRow(packageName = "com.v2ray.ang", appName = "v2rayNG"),
        ProxyAppRow(
            packageName = "com.example.a.very.long.package.name.that.gets.truncated",
            appName = "An application with a very long label that must be truncated"
        )
    )
    val selected = setOf("com.v2ray.ang")
    AppTheme {
        Column {
            PerAppProxyHeader(
                enabledProvider = { true },
                bypassProvider = { false },
                onAction = {},
                onInfoClick = {}
            )
            AppDivider()
            PerAppProxyList(
                appsProvider = { rows },
                selectedProvider = { selected },
                emptyResultProvider = { false },
                onAction = {}
            )
        }
    }
}

@Preview(showBackground = true)
@Preview(showBackground = true, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun PerAppProxyEmptyPreview() = AppTheme {
    PerAppProxyList(
        appsProvider = { emptyList() },
        selectedProvider = { emptySet() },
        emptyResultProvider = { true },
        onAction = {}
    )
}
