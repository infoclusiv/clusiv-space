package com.example.ui

import android.app.Application
import androidx.annotation.VisibleForTesting
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import androidx.credentials.CredentialManager
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.R
import com.google.firebase.Firebase
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow

internal data class TestAuthSession(
    val uid: String,
    val displayName: String? = null,
    val email: String? = null
)

@VisibleForTesting
internal var testAuthSessionOverride: TestAuthSession? = null

internal fun FirebaseAuth.authStateFlow(): Flow<FirebaseUser?> = callbackFlow {
    val listener = FirebaseAuth.AuthStateListener { auth ->
        trySend(auth.currentUser)
    }
    addAuthStateListener(listener)
    awaitClose { removeAuthStateListener(listener) }
}

@Composable
fun AppNavigation(auth: FirebaseAuth? = null) {
    val testOverride = testAuthSessionOverride
    if (testOverride != null) {
        AuthenticatedAppContent(
            uid = testOverride.uid,
            displayName = testOverride.displayName,
            email = testOverride.email,
            firestoreDb = null,
            onSignOut = {}
        )
        return
    }

    val context = LocalContext.current
    val resolvedAuth = remember(auth, context) {
        auth ?: run {
            if (FirebaseApp.getApps(context).isEmpty()) {
                runCatching { FirebaseApp.initializeApp(context) }
            }
            if (FirebaseApp.getApps(context).isNotEmpty()) {
                runCatching { Firebase.auth }.getOrNull()
            } else {
                null
            }
        }
    }

    if (resolvedAuth == null) {
        AuthScreen(onAuthSuccess = {})
        return
    }

    val currentUser by resolvedAuth.authStateFlow().collectAsStateWithLifecycle(initialValue = resolvedAuth.currentUser)
    val user = currentUser

    if (user == null) {
        AuthScreen(
            onAuthSuccess = { /* AuthStateListener updates currentUser reactively */ }
        )
    } else {
        val scope = rememberCoroutineScope()
        val credentialManager = remember(context) { CredentialManager.create(context) }
        val db = remember(context) {
            val databaseId = context.applicationContext.getString(R.string.firestore_database_id)
            FirebaseFirestore.getInstance(databaseId)
        }
        AuthenticatedAppContent(
            uid = user.uid,
            displayName = user.displayName,
            email = user.email,
            firestoreDb = db,
            onSignOut = {
                signOutFromGoogle(
                    credentialManager = credentialManager,
                    scope = scope
                )
            }
        )
    }
}

@Composable
private fun AuthenticatedAppContent(
    uid: String,
    displayName: String?,
    email: String?,
    firestoreDb: FirebaseFirestore?,
    onSignOut: () -> Unit
) {
    key(uid) {
        val reminderViewModel: ReminderViewModel = viewModel(
            key = "reminder_$uid",
            factory = viewModelFactory {
                initializer {
                    val app = checkNotNull(this[APPLICATION_KEY]) as Application
                    ReminderViewModel(
                        application = app,
                        firestoreDb = firestoreDb,
                        currentUserId = uid
                    )
                }
            }
        )
        val noteViewModel: NoteViewModel = viewModel(
            key = "note_$uid",
            factory = viewModelFactory {
                initializer {
                    val app = checkNotNull(this[APPLICATION_KEY]) as Application
                    NoteViewModel(
                        application = app,
                        firestoreDb = firestoreDb,
                        currentUserId = uid
                    )
                }
            }
        )

        ReminderApp(
            viewModel = reminderViewModel,
            noteViewModel = noteViewModel,
            userDisplayName = displayName,
            userEmail = email,
            onSignOut = {
                reminderViewModel.stopCloudSync()
                noteViewModel.stopCloudSync()
                onSignOut()
            }
        )
    }
}
