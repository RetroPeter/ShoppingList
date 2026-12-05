package com.retropeter.shoppinglist

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import com.retropeter.shoppinglist.ui.ShoppingListApp

class MainActivity : ComponentActivity() {

    private val vm: ShoppingListViewModel by viewModels {
        ShoppingListViewModelFactory(SettingsStore(applicationContext), FileOfflineStore.create(applicationContext))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        // Draw behind status/navigation bar; Scaffold hands out the insets.
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        // Only a fresh start: after a rotation the link was handled already,
        // and a start from "recents" replays the old intent.
        if (savedInstanceState == null &&
            intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY == 0
        ) {
            handleLink(intent)
        }
        setContent {
            ShoppingListApp(vm)
        }
    }

    override fun onStart() {
        super.onStart()
        vm.onForeground()
    }

    override fun onStop() {
        // A rotation restarts the activity, not the app: keep polling.
        if (!isChangingConfigurations) vm.onBackground()
        super.onStop()
    }

    /** singleTop: a share link opened while the app runs lands here. */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleLink(intent)
    }

    /** `shoppinglist://join?api=…#<code>` from a landing page. */
    private fun handleLink(intent: Intent) {
        if (intent.action != Intent.ACTION_VIEW) return
        intent.dataString?.let(vm::openLink)
    }
}
