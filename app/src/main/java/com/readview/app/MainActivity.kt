package com.readview.app

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.readview.app.model.ThemeMode
import com.readview.app.model.ViewerContent
import com.readview.app.ui.HomeScreen
import com.readview.app.ui.ViewerScreen
import com.readview.app.ui.theme.ReadViewTheme
import com.readview.app.viewmodel.ReadViewModel

class MainActivity : ComponentActivity() {

    private val viewModel: ReadViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)

        handleIncomingIntent(intent)

        setContent {
            val themeMode by viewModel.themeMode.collectAsStateWithLifecycle()
            val recentFiles by viewModel.recentFiles.collectAsStateWithLifecycle()
            val viewerState by viewModel.viewerState.collectAsStateWithLifecycle()
            val invertColors by viewModel.invertColors.collectAsStateWithLifecycle()
            val searchQuery by viewModel.searchQuery.collectAsStateWithLifecycle()
            val searchHits by viewModel.searchHits.collectAsStateWithLifecycle()
            val isSearching by viewModel.isSearching.collectAsStateWithLifecycle()
            val activeSearchIndex by viewModel.activeSearchIndex.collectAsStateWithLifecycle()

            val openDocumentLauncher = rememberLauncherForActivityResult(
                contract = ActivityResultContracts.OpenDocument()
            ) { uri: Uri? ->
                if (uri != null) {
                    viewModel.openUri(uri)
                }
            }

            ReadViewTheme(themeMode = themeMode) {
                if (viewerState is ViewerContent.Idle) {
                    HomeScreen(
                        themeMode = themeMode,
                        recentFiles = recentFiles,
                        onCycleTheme = {
                            val next = when (themeMode) {
                                ThemeMode.SYSTEM -> ThemeMode.LIGHT
                                ThemeMode.LIGHT -> ThemeMode.DARK
                                ThemeMode.DARK -> ThemeMode.SYSTEM
                            }
                            viewModel.setThemeMode(next)
                        },
                        onPickFile = {
                            openDocumentLauncher.launch(arrayOf("*/*"))
                        },
                        onOpenRecent = { recent ->
                            viewModel.openUri(recent.uriString.toUri(), recent.mimeType)
                        },
                        onRemoveRecent = viewModel::removeRecent,
                        onClearRecents = viewModel::clearAllRecents
                    )
                } else {
                    ViewerScreen(
                        content = viewerState,
                        invertColors = invertColors,
                        searchQuery = searchQuery,
                        searchHits = searchHits,
                        isSearching = isSearching,
                        activeSearchIndex = activeSearchIndex,
                        onToggleInvert = viewModel::toggleInvertColors,
                        onSearchQueryChange = viewModel::updateSearchQuery,
                        onStepSearch = viewModel::stepSearchHit,
                        renderPdfPage = viewModel::renderPdfPage,
                        onBack = viewModel::closeDocument
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
    }

    private fun handleIncomingIntent(intent: Intent?) {
        if (intent?.action == Intent.ACTION_VIEW) {
            val uri = intent.data ?: return
            viewModel.openUri(uri, intent.type)
        }
    }
}
