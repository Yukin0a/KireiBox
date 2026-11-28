package com.kireibox.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import com.kireibox.app.AppLanguage
import com.kireibox.designsystem.KireiColors
import com.kireibox.designsystem.components.KireiListGroup
import com.kireibox.designsystem.components.KireiListRow
import com.kireibox.designsystem.components.KireiListRowSpec
import com.kireibox.designsystem.components.KireiRowTrailing
import com.kireibox.i18n.R

@Composable
internal fun LanguageSettings(colors: KireiColors) {
    val shown = shownAppLanguage()
    KireiListGroup(colors, SettingsGroupSpacing) {
        AppLanguage.supported.forEach { language ->
            item(key = language) { LanguageChoiceRow(language, selected = language == shown, colors) }
        }
    }
}

@Composable
internal fun shownAppLanguage(): String = stringResource(R.string.language_tag)

@Composable
private fun LanguageChoiceRow(
    language: String,
    selected: Boolean,
    colors: KireiColors,
) {
    KireiListRow(
        spec =
            KireiListRowSpec(
                title = AppLanguage.nativeName(language),
                trailing = if (selected) KireiRowTrailing.Check else KireiRowTrailing.None,
            ),
        colors = colors,
        modifier =
            Modifier.semantics {
                this.selected = selected
                role = Role.RadioButton
            },
        onClick = { AppLanguage.select(language) },
    )
}
