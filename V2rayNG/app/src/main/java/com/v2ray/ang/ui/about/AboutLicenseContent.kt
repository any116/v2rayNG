package com.v2ray.ang.ui.about

import android.content.res.Configuration
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mikepenz.aboutlibraries.Libs
import com.mikepenz.aboutlibraries.ui.compose.LibraryDefaults
import com.mikepenz.aboutlibraries.ui.compose.m3.LibrariesContainer
import com.mikepenz.aboutlibraries.ui.compose.m3.libraryColors
import com.mikepenz.aboutlibraries.ui.compose.variant.LibrariesDensity
import com.mikepenz.aboutlibraries.ui.compose.variant.LibrariesVariant
import com.mikepenz.aboutlibraries.ui.compose.variant.LibraryActionMode
import com.mikepenz.aboutlibraries.ui.compose.variant.LibraryDetailMode
import com.v2ray.ang.R
import com.v2ray.ang.ui.components.AppTheme
import com.v2ray.ang.ui.components.NavigationBarsBottomPadding
import com.v2ray.ang.ui.components.verticalScrollbar

private val ErrorPadding = 16.dp
private val ErrorSpacing = 8.dp

@Composable
internal fun AboutLicenseContent(
    licenses: AboutLicenses,
    onAction: (AboutAction) -> Unit,
    modifier: Modifier = Modifier
) {
    when (licenses) {
        is AboutLicenses.Ready -> LicenseList(licenses.libraries, onAction, modifier)
        AboutLicenses.NotLoaded, AboutLicenses.Loading -> Box(
            modifier = modifier.fillMaxSize(),
            contentAlignment = Alignment.Center
        ) {
            CircularProgressIndicator(color = MaterialTheme.colorScheme.secondary)
        }
        AboutLicenses.Failed -> Column(
            modifier = modifier.fillMaxSize().padding(ErrorPadding),
            verticalArrangement = Arrangement.spacedBy(ErrorSpacing, Alignment.CenterVertically),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = stringResource(R.string.about_licenses_load_failed),
                style = MaterialTheme.typography.bodyLarge,
                textAlign = TextAlign.Center
            )
            TextButton(onClick = { onAction(AboutAction.RetryLicenses) }) {
                Text(stringResource(R.string.action_retry))
            }
        }
    }
}

@Composable
private fun LicenseList(libraries: Libs, onAction: (AboutAction) -> Unit, modifier: Modifier = Modifier) {
    val listState = rememberLazyListState()
    val contentPadding = NavigationBarsBottomPadding()
    // Route third-party links (including those in the details sheet) through the app's URL handling.
    val uriHandler = remember(onAction) {
        object : UriHandler {
            override fun openUri(uri: String) = onAction(AboutAction.LinkClicked(uri))
        }
    }

    CompositionLocalProvider(LocalUriHandler provides uriHandler) {
        LibrariesContainer(
            libraries = libraries,
            modifier = modifier
                .fillMaxSize()
                .verticalScrollbar(listState),
            lazyListState = listState,
            contentPadding = contentPadding,
            colors = LibraryDefaults.libraryColors(
                libraryBackgroundColor = MaterialTheme.colorScheme.surface
            ),
            variant = LibrariesVariant.Refined,
            density = LibrariesDensity.Compact,
            detailMode = LibraryDetailMode.Sheet,
            actionMode = LibraryActionMode.Icons,
            licenseDialogConfirmText = stringResource(R.string.action_ok)
        )
    }
}

@Preview(showBackground = true)
@Preview(showBackground = true, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun AboutLicenseContentPreview() = AppTheme {
    AboutLicenseContent(licenses = AboutLicenses.Failed, onAction = {})
}
