package com.vlife.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.vlife.app.ui.screens.CharacterEditScreen
import com.vlife.app.ui.screens.CharacterListScreen
import com.vlife.app.ui.screens.ChatScreen
import com.vlife.app.ui.screens.SettingsScreen

private const val ROUTE_LIST = "list"
private const val ROUTE_CHAT = "chat"
private const val ROUTE_EDIT = "edit"
private const val ROUTE_SETTINGS = "settings"

@Composable
fun VLifeApp(viewModel: AppViewModel = viewModel()) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()

    var route by rememberSaveable { mutableStateOf(ROUTE_LIST) }
    var backRoute by rememberSaveable { mutableStateOf(ROUTE_LIST) }
    var selectedId by rememberSaveable { mutableStateOf(-1L) }

    fun resetToList() {
        route = ROUTE_LIST
        backRoute = ROUTE_LIST
        selectedId = -1L
    }

    fun goBack() {
        if (backRoute == ROUTE_CHAT && selectedId != -1L) {
            route = ROUTE_CHAT
            backRoute = ROUTE_LIST
        } else {
            resetToList()
        }
    }

    fun navigate(to: String) {
        backRoute = route
        route = to
    }

    BackHandler(enabled = route != ROUTE_LIST) {
        goBack()
    }

    when (route) {
        ROUTE_LIST -> CharacterListScreen(
            characters = state.characters,
            loaded = state.loaded,
            onOpenCharacter = { character ->
                selectedId = character.id
                backRoute = ROUTE_LIST
                route = ROUTE_CHAT
            },
            onAddCharacter = {
                selectedId = -1L
                backRoute = ROUTE_LIST
                route = ROUTE_EDIT
            },
            onEditCharacter = { character ->
                selectedId = character.id
                backRoute = ROUTE_LIST
                route = ROUTE_EDIT
            },
            onOpenSettings = { navigate(ROUTE_SETTINGS) },
        )

        ROUTE_CHAT -> {
            val character = state.characters.firstOrNull { it.id == selectedId }
            if (character == null) {
                LaunchedEffect(state.loaded) {
                    if (state.loaded) resetToList()
                }
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
            } else {
                LaunchedEffect(character.id) {
                    viewModel.loadMessages(character.id)
                }
                val isActive = state.activeCharacterId == character.id
                ChatScreen(
                    character = character,
                    messages = if (isActive) state.messages else emptyList(),
                    isLoading = !isActive || state.messagesLoading,
                    isSending = character.id in state.sendingIds,
                    error = state.errors[character.id],
                    onSend = { text -> viewModel.sendMessage(character.id, text) },
                    onRetry = { viewModel.retry(character.id) },
                    onBack = { goBack() },
                    onEdit = { navigate(ROUTE_EDIT) },
                    onOpenSettings = { navigate(ROUTE_SETTINGS) },
                )
            }
        }

        ROUTE_EDIT -> {
            val editing = if (selectedId == -1L) null else state.characters.firstOrNull { it.id == selectedId }
            if (selectedId != -1L && editing == null) {
                LaunchedEffect(state.loaded) {
                    if (state.loaded) resetToList()
                }
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
            } else {
                CharacterEditScreen(
                    character = editing,
                    onBack = { goBack() },
                    onSave = { name, description, greeting, avatar, onResult ->
                        viewModel.saveCharacter(
                            id = editing?.id,
                            name = name,
                            description = description,
                            greeting = greeting,
                            avatar = avatar,
                        ) { success ->
                            onResult(success)
                            if (success) goBack()
                        }
                    },
                    onDelete = { onResult ->
                        val id = editing?.id
                        if (id == null) {
                            onResult(false)
                        } else {
                            viewModel.deleteCharacter(id) { success ->
                                onResult(success)
                                if (success) resetToList()
                            }
                        }
                    },
                )
            }
        }

        ROUTE_SETTINGS -> SettingsScreen(
            hasApiKey = state.hasApiKey,
            onBack = { goBack() },
            onSaveKey = { key, onResult ->
                viewModel.saveApiKey(key) { success -> onResult(success) }
            },
        )
    }
}
