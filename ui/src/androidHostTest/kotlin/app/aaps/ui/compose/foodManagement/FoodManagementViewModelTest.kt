package app.aaps.ui.compose.foodManagement

import app.aaps.core.data.model.FD
import app.aaps.core.data.model.FoodECarbsMethod
import app.aaps.core.data.model.FoodECarbsRule
import app.aaps.core.data.model.IDs
import app.aaps.core.data.ue.Sources
import app.aaps.core.interfaces.bolus.BatchAction
import app.aaps.core.interfaces.bolus.BatchExecutor
import app.aaps.core.interfaces.clientcontrol.ActionProgress
import app.aaps.core.interfaces.clientcontrol.FailureReason
import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.db.PersistenceLayer
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.resources.TextResolver
import app.aaps.core.interfaces.rx.bus.RxBus
import app.aaps.core.interfaces.rx.events.EventShowDialog
import app.aaps.core.interfaces.sync.NsClient
import app.aaps.core.keys.BooleanNonKey
import app.aaps.core.keys.StringNonKey
import app.aaps.core.keys.interfaces.ClientRole
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.ui.CoreUiStrings
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.util.Locale
import org.mockito.Mock
import org.mockito.MockitoAnnotations
import org.mockito.kotlin.any
import org.mockito.kotlin.argumentCaptor
import org.mockito.kotlin.eq
import org.mockito.kotlin.never
import org.mockito.kotlin.times
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever

@OptIn(ExperimentalCoroutinesApi::class)
internal class FoodManagementViewModelTest {

    @Mock private lateinit var persistenceLayer: PersistenceLayer
    @Mock private lateinit var aapsLogger: AAPSLogger
    @Mock private lateinit var batchExecutor: BatchExecutor
    @Mock private lateinit var nsClient: NsClient
    @Mock private lateinit var rh: TextResolver
    @Mock private lateinit var rxBus: RxBus
    @Mock private lateinit var config: Config
    @Mock private lateinit var preferences: Preferences

    private val dispatcher = StandardTestDispatcher()
    private val paired = MutableStateFlow(true)
    private val reachable = MutableStateFlow(true)
    private val role = MutableStateFlow(ClientRole.Caregiver)

    private lateinit var sut: FoodManagementViewModel

    @BeforeEach
    fun setUp() {
        MockitoAnnotations.openMocks(this)
        // StandardTestDispatcher defers the init{} launches until the scheduler runs, so construction stays clean
        // and the synchronous update methods are tested against the default state. The observeChanges() cold flow
        // is still built synchronously during init, so it must be stubbed non-null.
        Dispatchers.setMain(dispatcher)
        whenever(persistenceLayer.observeChanges(FD::class)).thenReturn(emptyFlow())
        whenever(nsClient.masterOrPairedClientFlow).thenReturn(paired)
        whenever(nsClient.masterReachable).thenReturn(reachable)
        whenever(nsClient.clientRole).thenReturn(role)
        whenever(rh.gs(CoreUiStrings.clientcontrol_fail_not_paired)).thenReturn("not paired")
        whenever(rh.gs(CoreUiStrings.clientcontrol_fail_not_reachable)).thenReturn("master offline")
        whenever(rh.gs(CoreUiStrings.clientcontrol_fail_not_allowed_for_role)).thenReturn("role")
        whenever(rh.gs(CoreUiStrings.add_food)).thenReturn("Add Food")
        whenever(rh.gs(CoreUiStrings.edit_food)).thenReturn("Edit Food")
        whenever(rh.gs(CoreUiStrings.removerecord)).thenReturn("Remove")
        whenever(preferences.get(StringNonKey.FoodLastECarbsRule)).thenReturn("")
        whenever(preferences.get(StringNonKey.FoodFavourites)).thenReturn("")
    }

    @AfterEach
    fun tearDown() = Dispatchers.resetMain()

    private fun build(client: Boolean): FoodManagementViewModel {
        whenever(config.AAPSCLIENT).thenReturn(client)
        return FoodManagementViewModel(persistenceLayer, aapsLogger, batchExecutor, nsClient, rh, rxBus, config, preferences).also { sut = it }
    }

    private fun runPending() = dispatcher.scheduler.advanceUntilIdle()

    @Test
    fun `default uiState is loading with empty filters`() {
        build(client = false)
        val state = sut.uiState.value
        assertThat(state.isLoading).isTrue()
        assertThat(state.searchQuery).isEmpty()
        assertThat(state.filterCategory).isNull()
        assertThat(state.filterSubCategory).isNull()
        assertThat(state.showEditor).isFalse()
        // Closed until the state is known
        assertThat(state.editAllowed).isFalse()
    }

    @Test
    fun `setSearchQuery updates the state`() {
        build(client = false)
        sut.setSearchQuery("apple")

        assertThat(sut.uiState.value.searchQuery).isEqualTo("apple")
    }

    @Test
    fun `setFilterCategory sets category and clears subcategory`() {
        build(client = false)
        sut.setFilterSubCategory("Sub")
        sut.setFilterCategory("Fruit")

        val state = sut.uiState.value
        assertThat(state.filterCategory).isEqualTo("Fruit")
        assertThat(state.filterSubCategory).isNull()
    }

    @Test
    fun `setFilterSubCategory updates the state`() {
        build(client = false)
        sut.setFilterSubCategory("Berries")

        assertThat(sut.uiState.value.filterSubCategory).isEqualTo("Berries")
    }

    @Test
    fun `editor update setters update the state`() {
        build(client = false)
        sut.updateEditorName("Banana")
        sut.updateEditorCategory("Fruit")
        sut.updateEditorSubCategory("Tropical")
        sut.updateEditorPortion("120")
        sut.updateEditorUnit("g")
        sut.updateEditorCarbs("27")
        sut.updateEditorFat("0")
        sut.updateEditorProtein("1")
        sut.updateEditorEnergy("105")

        val state = sut.uiState.value
        assertThat(state.editorName).isEqualTo("Banana")
        assertThat(state.editorCategory).isEqualTo("Fruit")
        assertThat(state.editorSubCategory).isEqualTo("Tropical")
        assertThat(state.editorPortion).isEqualTo("120")
        assertThat(state.editorUnit).isEqualTo("g")
        assertThat(state.editorCarbs).isEqualTo("27")
        assertThat(state.editorFat).isEqualTo("0")
        assertThat(state.editorProtein).isEqualTo("1")
        assertThat(state.editorEnergy).isEqualTo("105")
    }

    @Test
    fun `openEditor with null resets editor fields to defaults and shows editor`() {
        build(client = false)
        sut.updateEditorName("stale")
        sut.openEditor(null)

        val state = sut.uiState.value
        assertThat(state.showEditor).isTrue()
        assertThat(state.editorFood).isNull()
        assertThat(state.editorName).isEmpty()
        assertThat(state.editorUnit).isEqualTo("g")
        assertThat(state.editorSaveAttempted).isFalse()
    }

    @Test
    fun `closeEditor hides the editor`() {
        build(client = false)
        sut.openEditor(null)
        sut.closeEditor()

        assertThat(sut.uiState.value.showEditor).isFalse()
    }

    // ----- Who can change food -----

    @Test
    fun `the master can change food`() {
        build(client = false)
        runPending()

        assertThat(sut.uiState.value.editAllowed).isTrue()
        assertThat(sut.uiState.value.readOnlyReason).isNull()
    }

    @Test
    fun `a paired client with a reachable master and the caregiver role can change food`() {
        build(client = true)
        runPending()

        assertThat(sut.uiState.value.editAllowed).isTrue()
    }

    /** Each reason that keeps a client from reaching the master makes the list read-only, and says why. */
    @Test
    fun `a client that cannot reach the master only shows the food`() {
        build(client = true)

        paired.value = false
        runPending()
        assertThat(sut.uiState.value.editAllowed).isFalse()
        assertThat(sut.uiState.value.readOnlyReason).isEqualTo("not paired")

        paired.value = true
        reachable.value = false
        runPending()
        assertThat(sut.uiState.value.readOnlyReason).isEqualTo("master offline")

        reachable.value = true
        role.value = ClientRole.MealAssistant
        runPending()
        assertThat(sut.uiState.value.readOnlyReason).isEqualTo("role")

        role.value = ClientRole.Caregiver
        runPending()
        assertThat(sut.uiState.value.editAllowed).isTrue()
    }

    // ----- Saving and removing go through the master -----

    @Test
    fun `saving sends the food to the master and closes the editor when it is stored`() = runBlocking<Unit> {
        whenever(batchExecutor.prepare(any(), eq(Sources.Food), any())).thenReturn(ActionProgress.Prepared(id = 7))
        whenever(batchExecutor.commit(eq(7L), eq(Sources.Food), any(), any())).thenReturn(ActionProgress.Applied)
        build(client = true)
        runPending()
        val food = FD(id = 3, name = "Apple", portion = 100.0, carbs = 12, gi = 2, ids = IDs(nightscoutId = "f1"))
        sut.openEditor(food)
        sut.updateEditorCarbs("14")
        sut.updateEditorFat("")

        sut.saveFood()
        runPending()

        val captor = argumentCaptor<List<BatchAction>>()
        verify(batchExecutor).prepare(captor.capture(), eq(Sources.Food), eq("Edit Food"))
        val save = captor.firstValue.single() as BatchAction.FoodSave
        assertThat(save.food).isEqualTo(BatchAction.Remove.Ref(nsId = "f1", localId = 3))
        assertThat(save.carbs).isEqualTo(14)
        assertThat(save.fat).isNull()
        verify(persistenceLayer, never()).insertOrUpdateFood(any())
        assertThat(sut.uiState.value.showEditor).isFalse()
        assertThat(sut.uiState.value.editorSaving).isFalse()
    }

    @Test
    fun `a refused save keeps the editor open and says why`() = runBlocking<Unit> {
        whenever(batchExecutor.prepare(any(), eq(Sources.Food), any())).thenReturn(ActionProgress.Rejected(FailureReason.ExecutionFailed, "no"))
        build(client = false)
        runPending()
        sut.openEditor(null)
        sut.updateEditorName("Pear")

        sut.saveFood()
        runPending()

        verify(rxBus).send(any<EventShowDialog.Ok>())
        assertThat(sut.uiState.value.showEditor).isTrue()
    }

    @Test
    fun `nothing is sent while food cannot be changed`() = runBlocking<Unit> {
        paired.value = false
        build(client = true)
        runPending()
        sut.openEditor(null)
        sut.updateEditorName("Pear")

        sut.saveFood()
        runPending()

        verify(batchExecutor, never()).prepare(any(), any(), any())
    }

    @Test
    fun `removing asks the master to describe the removal`() = runBlocking<Unit> {
        whenever(batchExecutor.prepare(any(), eq(Sources.Food), any())).thenReturn(ActionProgress.Prepared(id = 9))
        build(client = false)
        runPending()
        sut.openEditor(FD(id = 3, name = "Apple", portion = 100.0, carbs = 12, ids = IDs(nightscoutId = "f1")))

        sut.deleteAndCloseEditor()
        runPending()

        val captor = argumentCaptor<List<BatchAction>>()
        verify(batchExecutor).prepare(captor.capture(), eq(Sources.Food), any())
        val remove = captor.firstValue.single() as BatchAction.Remove
        assertThat(remove.kind).isEqualTo(BatchAction.Remove.Kind.FOOD)
        assertThat(remove.records).containsExactly(BatchAction.Remove.Ref(nsId = "f1", localId = 3))
        assertThat(sut.removal.confirmation.value?.id).isEqualTo(9)
        assertThat(sut.uiState.value.showEditor).isFalse()
    }

    // ----- The eCarbs formula, amounts and favourites -----

    /** The master stores every save, as the real one does. */
    private fun masterStores() = runBlocking<Unit> {
        whenever(batchExecutor.prepare(any(), eq(Sources.Food), any())).thenReturn(ActionProgress.Prepared(id = 7))
        whenever(batchExecutor.commit(eq(7L), eq(Sources.Food), any(), any())).thenReturn(ActionProgress.Applied)
    }

    private fun sentSaves(count: Int = 1): List<BatchAction.FoodSave> = runBlocking {
        val captor = argumentCaptor<List<BatchAction>>()
        verify(batchExecutor, times(count)).prepare(captor.capture(), eq(Sources.Food), any())
        captor.allValues.map { it.single() as BatchAction.FoodSave }
    }

    @Test
    fun `a food is edited as saved, with its own amount and nutrients`() {
        build(client = false)
        sut.openEditor(FD(id = 7, name = "Meal", portion = 200.0, carbs = 50, protein = 20, fat = 10, energy = 1000, askAmount = false))
        assertThat(sut.uiState.value.editorPortion).isEqualTo("200")
        assertThat(sut.uiState.value.editorUnit).isEqualTo("g")
        assertThat(sut.uiState.value.editorCarbs).isEqualTo("50")
        assertThat(sut.uiState.value.editorEnergy).isEqualTo("1000")
        assertThat(sut.uiState.value.editorAskAmount).isFalse()
        assertThat(sut.uiState.value.editorCanSave).isTrue()
    }

    @Test
    fun `a new food starts as 100 g, asked for every time`() {
        build(client = false)
        sut.openEditor()
        assertThat(sut.uiState.value.editorPortion).isEqualTo("100")
        assertThat(sut.uiState.value.editorUnit).isEqualTo("g")
        assertThat(sut.uiState.value.editorAskAmount).isTrue()
    }

    @Test
    fun `foods in pieces keep their unit and nutrients and need no weight`() {
        build(client = false)
        sut.openEditor(FD(id = 7, name = "Meal", portion = 2.0, unit = "pieces", carbs = 50, protein = 20, fat = 10))
        assertThat(sut.uiState.value.editorPortion).isEqualTo("2")
        assertThat(sut.uiState.value.editorUnit).isEqualTo("pieces")
        assertThat(sut.uiState.value.editorCanSave).isTrue()
        sut.updateEditorPortion("NaN")
        assertThat(sut.uiState.value.editorCanSave).isFalse()
    }

    @Test
    fun `an amount with decimals opens unchanged and can be saved on a comma locale`() {
        build(client = false)
        val locale = Locale.getDefault()
        Locale.setDefault(Locale.forLanguageTag("lt"))
        try {
            sut.openEditor(FD(id = 7, name = "Meal", portion = 2.25, unit = "pieces", carbs = 50))
            assertThat(sut.uiState.value.editorPortion).isEqualTo("2.25")
            assertThat(sut.uiState.value.editorCanSave).isTrue()
        } finally {
            Locale.setDefault(locale)
        }
    }

    @Test
    fun `a new amount or unit keeps the nutrients and clears only a fixed eCarbs amount`() {
        build(client = false)
        val rule = FoodECarbsRule(method = FoodECarbsMethod.FPU, durationHours = 3, manualGrams = 5.0)
        sut.openEditor(FD(id = 7, name = "Meal", portion = 2.0, unit = "pieces", carbs = 50, protein = 20, fat = 10, eCarbsRule = rule))

        sut.updateEditorPortion("3")
        assertThat(sut.uiState.value.editorCarbs).isEqualTo("50")
        assertThat(sut.uiState.value.editorECarbsRule.manualGrams).isNull()
        assertThat(sut.uiState.value.editorECarbsRule.method).isEqualTo(FoodECarbsMethod.FPU)

        sut.updateEditorECarbsRule(rule)
        sut.updateEditorUnit("slices")
        assertThat(sut.uiState.value.editorECarbsRule.manualGrams).isNull()
    }

    @Test
    fun `no nutrient may weigh more than a food in grams or kg`() {
        build(client = false)
        sut.openEditor(FD(id = 7, name = "Slice", portion = 25.0, carbs = 20, protein = 2, fat = 1))
        assertThat(sut.uiState.value.editorCanSave).isTrue()
        sut.updateEditorCarbs("30")
        assertThat(sut.uiState.value.editorCanSave).isFalse()
        sut.updateEditorUnit("kg")
        assertThat(sut.uiState.value.editorCanSave).isTrue()
        sut.updateEditorUnit("pieces")
        sut.updateEditorCarbs("300")
        assertThat(sut.uiState.value.editorCanSave).isTrue()
    }

    @Test
    fun `the eCarbs formula and the ask amount choice are sent to the master`() {
        masterStores()
        build(client = true)
        runPending()
        sut.openEditor()
        sut.updateEditorAskAmount(false)
        sut.updateEditorName("Slice")
        sut.updateEditorPortion("30")
        sut.updateEditorCarbs("15")
        sut.updateEditorProtein("12")
        sut.updateEditorFat("5")
        sut.updateEditorECarbsEnabled(true)
        val rule = FoodECarbsRule(method = FoodECarbsMethod.FPU, durationHours = 3, manualGrams = 7.5)
        sut.updateEditorECarbsRule(rule)

        sut.saveFood()
        runPending()

        val save = sentSaves().single()
        assertThat(save.askAmount).isFalse()
        assertThat(save.portion).isEqualTo(30.0)
        assertThat(save.unit).isEqualTo("g")
        assertThat(save.eCarbsRule).isEqualTo(rule)
        runBlocking { verify(persistenceLayer, never()).insertOrUpdateFood(any()) }
        assertThat(sut.uiState.value.showEditor).isFalse()
        // A fixed amount belongs to one food, so it is not carried to the next one
        verify(preferences).put(StringNonKey.FoodLastECarbsRule, rule.copy(manualGrams = null).toJsonString())
    }

    @Test
    fun `disabling a saved rule removes it and unrelated edits keep it`() {
        masterStores()
        build(client = false)
        runPending()
        val rule = FoodECarbsRule(method = FoodECarbsMethod.FPU, durationHours = 3)
        val food = FD(id = 7, name = "Meal", portion = 100.0, carbs = 25, fat = 5, protein = 10, eCarbsRule = rule)
        sut.openEditor(food)
        sut.updateEditorName("Renamed meal")
        sut.saveFood()
        runPending()
        sut.openEditor(food)
        sut.updateEditorECarbsEnabled(false)
        sut.saveFood()
        runPending()

        val saves = sentSaves(2)
        assertThat(saves[0].eCarbsRule).isEqualTo(rule)
        assertThat(saves[1].eCarbsRule).isNull()
    }

    @Test
    fun `favourites are saved and the favourites filter shows only them`() {
        val apple = FD(id = 1, name = "Apple", portion = 100.0, carbs = 12)
        val bread = FD(id = 2, name = "Bread", portion = 100.0, carbs = 50)
        runBlocking { whenever(persistenceLayer.getFoods()).thenReturn(listOf(apple, bread)) }
        build(client = false)
        val collector = TestScope(dispatcher)
        sut.filteredFoods.launchIn(collector)
        runPending()

        sut.toggleFavourite(bread)
        sut.setShowFavouritesOnly(true)
        runPending()

        verify(preferences).put(StringNonKey.FoodFavourites, "2")
        verify(preferences).put(BooleanNonKey.FoodShowFavouritesOnly, true)
        assertThat(sut.filteredFoods.value).containsExactly(bread)

        sut.toggleFavourite(bread)
        runPending()
        verify(preferences).put(StringNonKey.FoodFavourites, "")
        assertThat(sut.filteredFoods.value).isEmpty()
        collector.cancel()
    }

    @Test
    fun `the editor star marks a new food as favourite when it is in the database`() {
        masterStores()
        val soup = FD(id = 19, name = "Soup", portion = 100.0, carbs = 5)
        runBlocking { whenever(persistenceLayer.getFoods()).thenReturn(emptyList(), listOf(soup)) }
        build(client = false)
        runPending()
        sut.openEditor()
        sut.updateEditorName("Soup")
        sut.updateEditorCarbs("5")
        sut.updateEditorFavourite(true)
        verify(preferences, never()).put(eq(StringNonKey.FoodFavourites), any<String>())

        sut.saveFood()
        runPending()

        verify(preferences).put(StringNonKey.FoodFavourites, "19")
        assertThat(sut.uiState.value.favouriteIds).containsExactly(19L)
    }

    @Test
    fun `the editor star shows and removes an existing favourite, and Cancel keeps it`() {
        masterStores()
        whenever(preferences.get(StringNonKey.FoodFavourites)).thenReturn("7")
        val food = FD(id = 7, name = "Meal", portion = 100.0, carbs = 25)
        runBlocking { whenever(persistenceLayer.getFoods()).thenReturn(listOf(food)) }
        build(client = false)
        runPending()

        sut.openEditor(food)
        assertThat(sut.uiState.value.editorFavourite).isTrue()
        sut.updateEditorFavourite(false)
        sut.closeEditor()
        assertThat(sut.uiState.value.favouriteIds).containsExactly(7L)

        sut.openEditor(food)
        sut.updateEditorFavourite(false)
        sut.saveFood()
        runPending()
        verify(preferences).put(StringNonKey.FoodFavourites, "")
        assertThat(sut.uiState.value.favouriteIds).isEmpty()
    }

    @Test
    fun `saved favourites and the filter choice are read on start`() {
        whenever(preferences.get(StringNonKey.FoodFavourites)).thenReturn("3, 7,bad")
        whenever(preferences.get(BooleanNonKey.FoodShowFavouritesOnly)).thenReturn(true)
        build(client = false)
        assertThat(sut.uiState.value.favouriteIds).containsExactly(3L, 7L)
        assertThat(sut.uiState.value.showFavouritesOnly).isTrue()
    }

    @Test
    fun `a food without a formula starts from the last saved formula but leaves it off`() {
        val last = FoodECarbsRule(method = FoodECarbsMethod.MODIFIED_FPU, delayMinutes = 60, durationHours = 4, carbsNowPercent = 80)
        whenever(preferences.get(StringNonKey.FoodLastECarbsRule)).thenReturn(last.toJsonString())
        build(client = false)
        sut.openEditor(FD(id = 3, name = "Bread", portion = 100.0, carbs = 50, fat = 2, protein = 8))
        assertThat(sut.uiState.value.editorECarbsRule).isEqualTo(last)
        assertThat(sut.uiState.value.editorUseECarbs).isFalse()
    }

    @Test
    fun `a food with its own formula keeps it`() {
        val own = FoodECarbsRule(method = FoodECarbsMethod.FPU, durationHours = 3)
        val last = FoodECarbsRule(method = FoodECarbsMethod.MODIFIED_FPU, durationHours = 4)
        whenever(preferences.get(StringNonKey.FoodLastECarbsRule)).thenReturn(last.toJsonString())
        build(client = false)
        sut.openEditor(FD(id = 3, name = "Meal", portion = 100.0, carbs = 25, fat = 5, protein = 10, eCarbsRule = own))
        assertThat(sut.uiState.value.editorECarbsRule).isEqualTo(own)
    }

    @Test
    fun `a fixed amount saves without protein and fat`() {
        build(client = false)
        sut.openEditor()
        sut.updateEditorName("Sauce")
        sut.updateEditorCarbs("10")
        sut.updateEditorECarbsRule(FoodECarbsRule(durationHours = 3, manualGrams = 5.0))
        sut.updateEditorECarbsEnabled(true)
        assertThat(sut.uiState.value.editorCanSave).isTrue()
        sut.updateEditorECarbsRule(FoodECarbsRule(method = FoodECarbsMethod.FPU, durationHours = 3))
        assertThat(sut.uiState.value.editorCanSave).isFalse()
        sut.updateEditorFat("5")
        assertThat(sut.uiState.value.editorCanSave).isTrue()
    }

    @Test
    fun `invalid nutrients or incomplete enabled rules cannot save`() {
        masterStores()
        build(client = false)
        runPending()
        sut.openEditor()
        sut.updateEditorName("Meal")
        sut.updateEditorCarbs("-1")
        sut.saveFood()
        sut.updateEditorCarbs("20")
        sut.updateEditorECarbsEnabled(true)
        sut.saveFood()
        runPending()
        runBlocking { verify(batchExecutor, never()).prepare(any(), any(), any()) }
        assertThat(sut.uiState.value.showEditor).isTrue()
    }

    @Test
    fun `changing protein or fat clears the fixed amount`() {
        build(client = false)
        sut.updateEditorECarbsRule(FoodECarbsRule(durationHours = 3, manualGrams = 5.0))
        sut.updateEditorProtein("20")
        assertThat(sut.uiState.value.editorECarbsRule.manualGrams).isNull()
    }
}
