package work.foofish.apinspector.apifox.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.collections.immutable.ImmutableList
import work.foofish.apinspector.R
import work.foofish.apinspector.apifox.ApifoxImportUiState
import work.foofish.apinspector.apifox.ApifoxImportViewModel
import work.foofish.apinspector.apifox.ApifoxProject
import work.foofish.apinspector.apifox.ApifoxStep
import work.foofish.apinspector.apifox.ApifoxTeam
import work.foofish.apinspector.spec.ImportFailure
import work.foofish.apinspector.ui.component.LoadingState
import work.foofish.apinspector.ui.component.SearchField
import work.foofish.apinspector.ui.component.SectionLabel
import work.foofish.apinspector.ui.component.fieldColors
import work.foofish.apinspector.ui.text.message
import work.foofish.apinspector.ui.theme.card

/**
 * 从 Apifox 导入（PRD 2）：填写个人访问令牌，再从它能访问的项目中选择一个。
 *
 * @param onImport 选中项目后调用；导入本身与其他方式一样由首页执行并展示结果。
 */
@Composable
fun ApifoxImportSheet(
    onImport: (ApifoxProject) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: ApifoxImportViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        modifier = modifier,
        // 项目可能很多，只允许隐藏与完全展开。
        sheetState = rememberBottomSheetState(SheetValue.Hidden, setOf(SheetValue.Hidden, SheetValue.Expanded)),
    ) {
        ApifoxImportContent(
            state = state,
            onSubmitToken = viewModel::submitToken,
            onChangeToken = viewModel::changeToken,
            onRetry = viewModel::reload,
            onQueryChange = viewModel::onQueryChange,
            onImport = onImport,
        )
    }
}

@Composable
private fun ApifoxImportContent(
    state: ApifoxImportUiState,
    onSubmitToken: (String) -> Unit,
    onChangeToken: () -> Unit,
    onRetry: () -> Unit,
    onQueryChange: (String) -> Unit,
    onImport: (ApifoxProject) -> Unit,
) {
    Column(
        modifier = Modifier.padding(horizontal = SheetPadding).navigationBarsPadding(),
        verticalArrangement = Arrangement.spacedBy(SheetSpacing),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(R.string.apifox_title),
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.weight(1f),
            )
            if (state.step is ApifoxStep.Projects || state.step is ApifoxStep.Failed) {
                TextButton(onClick = onChangeToken) { Text(stringResource(R.string.apifox_change_token)) }
            }
        }
        when (val step = state.step) {
            ApifoxStep.Starting, ApifoxStep.LoadingProjects -> Progress()
            is ApifoxStep.TokenRequired -> TokenForm(step, onSubmitToken)
            is ApifoxStep.Failed -> LoadFailed(step.failure, onRetry)
            is ApifoxStep.Projects -> ProjectPicker(step, onQueryChange, onImport)
        }
    }
}

@Composable
private fun Progress() {
    LoadingState(Modifier.fillMaxWidth().height(PlaceholderHeight))
}

@Composable
private fun ColumnScope.TokenForm(
    step: ApifoxStep.TokenRequired,
    onSubmit: (String) -> Unit,
) {
    val token = rememberTextFieldState()
    val canSubmit = token.text.isNotBlank() && !step.verifying
    Text(
        stringResource(R.string.apifox_token_hint),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    OutlinedSecureTextField(
        state = token,
        modifier = Modifier.fillMaxWidth(),
        label = { Text(stringResource(R.string.apifox_token_label)) },
        supportingText = step.failure?.let { failure -> { Text(failure.message()) } },
        isError = step.failure != null,
        enabled = !step.verifying,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
        onKeyboardAction = { if (canSubmit) onSubmit(token.text.toString()) },
        shape = MaterialTheme.shapes.medium,
        colors = fieldColors(),
    )
    Button(
        onClick = { onSubmit(token.text.toString()) },
        modifier = Modifier.align(Alignment.End).padding(bottom = SheetPadding),
        enabled = canSubmit,
    ) {
        if (step.verifying) {
            LoadingIndicator(Modifier.size(ButtonDefaults.IconSize), color = LocalContentColor.current)
        } else {
            Text(stringResource(R.string.apifox_list_projects))
        }
    }
}

@Composable
private fun LoadFailed(
    failure: ImportFailure,
    onRetry: () -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(bottom = SheetPadding),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(SheetSpacing),
    ) {
        Text(stringResource(R.string.apifox_load_failed), style = MaterialTheme.typography.titleMedium)
        Text(
            failure.message(),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        Button(onClick = onRetry) { Text(stringResource(R.string.action_retry)) }
    }
}

@Composable
private fun ColumnScope.ProjectPicker(
    step: ApifoxStep.Projects,
    onQueryChange: (String) -> Unit,
    onImport: (ApifoxProject) -> Unit,
) {
    if (!step.hasProjects) {
        Text(
            stringResource(R.string.apifox_no_projects),
            modifier = Modifier.fillMaxWidth().padding(bottom = SheetPadding),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        return
    }
    SearchField(
        placeholder = stringResource(R.string.apifox_search_placeholder),
        onQueryChange = onQueryChange,
        modifier = Modifier.fillMaxWidth(),
    )
    LazyColumn(
        // 不填满：项目少时面板随内容收缩。
        modifier = Modifier.weight(1f, fill = false),
        verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap),
    ) {
        if (step.teams.isEmpty()) {
            item(key = NO_MATCH_KEY) {
                Text(
                    stringResource(R.string.apifox_no_match),
                    modifier = Modifier.fillMaxWidth().padding(vertical = SheetPadding),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
            }
        }
        teams(step.teams, onImport)
        item(key = BOTTOM_KEY) { Spacer(Modifier.height(SheetPadding)) }
    }
}

private fun LazyListScope.teams(
    teams: ImmutableList<ApifoxTeam>,
    onImport: (ApifoxProject) -> Unit,
) {
    teams.forEach { team ->
        item(key = TEAM_KEY_PREFIX + team.id) { SectionLabel(team.name, Modifier.animateItem()) }
        itemsIndexed(team.projects, key = { _, project -> PROJECT_KEY_PREFIX + project.id }) { index, project ->
            // 只读项目仍然列出（否则用户会以为项目丢了），但不可选择并说明原因。
            val supporting = if (project.exportable) project.description else stringResource(R.string.apifox_read_only)
            SegmentedListItem(
                onClick = { onImport(project) },
                shapes = ListItemDefaults.segmentedShapes(index, team.projects.size),
                modifier = Modifier.animateItem(),
                enabled = project.exportable,
                supportingContent =
                    supporting.takeIf { it.isNotBlank() }?.let { text ->
                        { Text(text, maxLines = 2, overflow = TextOverflow.Ellipsis) }
                    },
                colors = ListItemDefaults.segmentedColors(containerColor = MaterialTheme.colorScheme.card),
            ) {
                Text(project.name, style = MaterialTheme.typography.titleMediumEmphasized, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

private val SheetPadding = 24.dp
private val SheetSpacing = 16.dp
private val PlaceholderHeight = 160.dp
private const val NO_MATCH_KEY = "no-match"
private const val BOTTOM_KEY = "bottom"
private const val TEAM_KEY_PREFIX = "team-"
private const val PROJECT_KEY_PREFIX = "project-"
