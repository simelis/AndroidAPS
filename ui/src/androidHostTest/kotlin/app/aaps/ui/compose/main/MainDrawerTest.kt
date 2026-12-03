package app.aaps.ui.compose.main

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.material3.DrawerState
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import app.aaps.core.interfaces.navigation.ElementType
import app.aaps.core.ui.compose.navigation.NavigationRequest
import app.aaps.ui.search.M3SearchBar
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import app.aaps.core.ui.R as CoreUiR

/** The menu holds the search field and Settings, because the main screen has no top bar for them. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class MainDrawerTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val drawerState = DrawerState(DrawerValue.Closed)
    private lateinit var scope: CoroutineScope
    private var searchActive by mutableStateOf(false)
    private val opened = mutableListOf<NavigationRequest>()

    private lateinit var settings: String
    private lateinit var statistics: String

    @Before
    fun setUp() {
        val context: Context = RuntimeEnvironment.getApplication()
        settings = context.getString(CoreUiR.string.settings)
        statistics = context.getString(CoreUiR.string.statistics)
    }

    private fun openMenu() {
        compose.setContent {
            scope = rememberCoroutineScope()
            MaterialTheme {
                ModalNavigationDrawer(
                    drawerState = drawerState,
                    drawerContent = {
                        MainDrawer(
                            drawerState = drawerState,
                            versionName = VERSION,
                            onNavigate = { opened.add(it) },
                            isTreatmentsEnabled = true,
                            isSimpleMode = false,
                            showExit = true,
                            searchBar = {
                                M3SearchBar(
                                    query = "",
                                    isActive = searchActive,
                                    onQueryChange = {},
                                    onClearClick = {},
                                    onActiveChange = { searchActive = it },
                                    modifier = Modifier.focusProperties { canFocus = drawerState.isOpen }
                                )
                            },
                            searchResults = if (searchActive) ({ Text(RESULTS) }) else null
                        )
                    }
                ) {}
            }
        }
        compose.runOnIdle { scope.launch { drawerState.open() } }
        compose.waitForIdle()
        assertThat(drawerState.isOpen).isTrue()
    }

    @Test
    fun theMenuOpensWithTheSearchFieldButWithoutTheKeyboard() {
        openMenu()

        compose.onNode(hasSetTextAction()).assertIsDisplayed().assertIsNotFocused()
        compose.onNodeWithText(statistics).assertIsDisplayed()
        assertThat(searchActive).isFalse()
    }

    @Test
    fun settingsOpensFromTheMenu() {
        openMenu()

        compose.onNodeWithText(settings).performScrollTo().performClick()

        assertThat(opened).containsExactly(NavigationRequest.Element(ElementType.SETTINGS))
    }

    @Test
    fun theResultsTakeThePlaceOfTheMenuItems() {
        openMenu()

        compose.onNode(hasSetTextAction()).performClick()

        compose.onNodeWithText(RESULTS).assertIsDisplayed()
        compose.onNodeWithText(statistics).assertDoesNotExist()
    }

    @Test
    fun backDuringASearchDoesNotLeaveTheApp() {
        openMenu()
        compose.onNode(hasSetTextAction()).performClick()

        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()

        assertThat(compose.activity.isFinishing).isFalse()
        assertThat(drawerState.isClosed || !searchActive).isTrue()
    }

    @Test
    @Config(qualifiers = "w780dp-h360dp-land")
    fun aLowWindowLeavesOutTheNameSoTheItemsHaveRoom() {
        openMenu()

        compose.onNodeWithText(VERSION, substring = true).assertDoesNotExist()
        compose.onNode(hasSetTextAction()).assertIsDisplayed()
        compose.onNodeWithText(settings).performScrollTo().assertIsDisplayed()
    }

    private companion object {

        const val VERSION = "9.9.9"
        const val RESULTS = "search results"
    }
}
