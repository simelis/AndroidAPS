package app.aaps.ui.compose.foodManagement

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.aaps.core.data.model.FD
import app.aaps.core.data.model.FoodECarbsRule
import app.aaps.core.data.ue.Sources
import app.aaps.core.interfaces.bolus.BatchAction
import app.aaps.core.interfaces.bolus.BatchExecutor
import app.aaps.core.interfaces.clientcontrol.ActionProgress
import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.db.PersistenceLayer
import app.aaps.core.interfaces.db.observeChanges
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.resources.TextResolver
import app.aaps.core.interfaces.rx.bus.RxBus
import app.aaps.core.interfaces.sync.NsClient
import app.aaps.core.keys.BooleanNonKey
import app.aaps.core.keys.StringNonKey
import app.aaps.core.keys.interfaces.ClientRole
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.ui.CoreUiStrings
import app.aaps.core.ui.clientcontrol.RecordRemoval
import app.aaps.core.ui.clientcontrol.showActionFailure
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.binding
import dev.zacsweers.metrox.viewmodel.ViewModelKey
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

// Registers itself: @ViewModelKey infers the key from the class. No graph entry, and deliberately
// unscoped so each screen gets its own.
@ContributesIntoMap(AppScope::class, binding = binding<ViewModel>())
@ViewModelKey
@Inject
class FoodManagementViewModel(
    private val persistenceLayer: PersistenceLayer,
    private val aapsLogger: AAPSLogger,
    private val batchExecutor: BatchExecutor,
    private val nsClient: NsClient,
    private val rh: TextResolver,
    private val rxBus: RxBus,
    private val config: Config,
    private val preferences: Preferences,
) : ViewModel() {

    // A new food saved on a client gets its id only when it comes back from the master: its star waits for it
    private var pendingFavourite: PendingFavourite? = null

    private class PendingFavourite(val name: String, val knownIds: Set<Long>)

    private val _uiState = MutableStateFlow(FoodManagementUiState())
    val uiState: StateFlow<FoodManagementUiState> = _uiState.asStateFlow()

    /**
     * Removing a food: the master describes it, the user confirms it, the master removes it. Food is shared, and the
     * master is its only writer, as for every other record (see `RecordRemovalDialog`).
     */
    val removal = RecordRemoval(batchExecutor, rh, rxBus, config, viewModelScope, Sources.Food)

    /** Derived: foods filtered by current search query and category/subcategory filters */
    val filteredFoods: StateFlow<List<FD>> = uiState
        .map { s ->
            s.foods.filter { food ->
                (s.searchQuery.isBlank() || food.name.contains(s.searchQuery, ignoreCase = true))
                    && (!s.showFavouritesOnly || food.id in s.favouriteIds)
                    && (s.filterCategory == null || food.category == s.filterCategory)
                    && (s.filterSubCategory == null || food.subCategory == s.filterSubCategory)
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** Derived: subcategories available for the currently selected category filter */
    val filteredSubCategories: StateFlow<List<String>> = uiState
        .map { s ->
            val foods = s.foods
            val cat = s.filterCategory
            val relevant = if (cat != null) foods.filter { it.category == cat } else foods
            relevant.mapNotNull { it.subCategory }.filter { it.isNotBlank() }.distinct().sorted()
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    init {
        _uiState.update {
            it.copy(
                favouriteIds = preferences.get(StringNonKey.FoodFavourites).split(',').mapNotNull { id -> id.trim().toLongOrNull() }.toSet(),
                showFavouritesOnly = preferences.get(BooleanNonKey.FoodShowFavouritesOnly)
            )
        }
        loadData()
        observeChanges()
        observeAccess()
    }

    /**
     * Food can be changed where the change reaches the master and from there every phone: on the master, or on a
     * client that is paired, whose master is reachable and whose role allows it. Otherwise the list stays readable.
     */
    private fun observeAccess() {
        combine(nsClient.masterOrPairedClientFlow, nsClient.masterReachable, nsClient.clientRole) { paired, reachable, role ->
            readOnlyReason(paired, reachable, role)
        }
            .onEach { reason -> _uiState.update { it.copy(editAllowed = reason == null, readOnlyReason = reason) } }
            .launchIn(viewModelScope)
    }

    private fun readOnlyReason(paired: Boolean, reachable: Boolean, role: ClientRole): String? = when {
        !config.AAPSCLIENT                  -> null
        !paired                             -> rh.gs(CoreUiStrings.clientcontrol_fail_not_paired)
        !reachable                          -> rh.gs(CoreUiStrings.clientcontrol_fail_not_reachable)
        !role.allows(ClientRole.Caregiver) -> rh.gs(CoreUiStrings.clientcontrol_fail_not_allowed_for_role)
        else                                -> null
    }

    @OptIn(FlowPreview::class)
    private fun observeChanges() {
        persistenceLayer.observeChanges<FD>()
            .debounce(1000L)
            .onEach { loadData() }
            .launchIn(viewModelScope)
    }

    private fun loadData() {
        viewModelScope.launch {
            try {
                val foods = persistenceLayer.getFoods()
                pendingFavourite?.let { pending ->
                    foods.firstOrNull { it.name == pending.name && it.id !in pending.knownIds }?.let {
                        pendingFavourite = null
                        setFavourite(it.id, true)
                    }
                }
                val categories = foods.mapNotNull { it.category }.filter { it.isNotBlank() }.distinct().sorted()
                val subCategories = foods.mapNotNull { it.subCategory }.filter { it.isNotBlank() }.distinct().sorted()
                _uiState.update {
                    it.copy(
                        foods = foods,
                        allCategories = categories,
                        allSubCategories = subCategories,
                        isLoading = false
                    )
                }
            } catch (e: Exception) {
                aapsLogger.error(LTag.UI, "Failed to load foods", e)
                _uiState.update { it.copy(isLoading = false) }
            }
        }
    }

    fun setSearchQuery(query: String) {
        _uiState.update { it.copy(searchQuery = query) }
    }

    fun toggleFavourite(food: FD) = setFavourite(food.id, food.id !in uiState.value.favouriteIds)

    private fun setFavourite(id: Long, favourite: Boolean) {
        val ids = uiState.value.favouriteIds.let { if (favourite) it + id else it - id }
        preferences.put(StringNonKey.FoodFavourites, ids.sorted().joinToString(","))
        _uiState.update { it.copy(favouriteIds = ids) }
    }

    fun setShowFavouritesOnly(show: Boolean) {
        preferences.put(BooleanNonKey.FoodShowFavouritesOnly, show)
        _uiState.update { it.copy(showFavouritesOnly = show) }
    }

    fun setFilterCategory(category: String?) {
        _uiState.update { it.copy(filterCategory = category, filterSubCategory = null) }
    }

    fun setFilterSubCategory(subCategory: String?) {
        _uiState.update { it.copy(filterSubCategory = subCategory) }
    }

    fun openEditor(food: FD? = null) {
        val rule = food?.eCarbsRule
        _uiState.update {
            it.copy(
                editorAskAmount = food?.askAmount ?: true,
                editorFood = food, editorName = food?.name ?: "",
                editorCategory = food?.category ?: "", editorSubCategory = food?.subCategory ?: "",
                editorCarbs = food?.carbs?.toString() ?: "",
                editorFat = food?.fat?.toString() ?: "",
                editorProtein = food?.protein?.toString() ?: "",
                editorEnergy = food?.energy?.toString() ?: "",
                editorPortion = food?.portion?.toEditText() ?: "100",
                editorUnit = food?.unit ?: "g",
                editorECarbsRule = rule ?: lastSavedRule() ?: FoodECarbsRule(), editorUseECarbs = rule != null,
                editorFavourite = food != null && food.id in it.favouriteIds,
                editorSaveAttempted = false, editorSaving = false, editorSaveFailed = false, showEditor = true
            )
        }
    }

    private fun lastSavedRule(): FoodECarbsRule? = FoodECarbsRule.fromJsonString(preferences.get(StringNonKey.FoodLastECarbsRule).ifBlank { null })

    fun closeEditor() {
        _uiState.update { it.copy(showEditor = false) }
    }

    fun updateEditorName(v: String) = _uiState.update { it.copy(editorName = v) }
    fun updateEditorCategory(v: String) = _uiState.update { it.copy(editorCategory = v) }
    fun updateEditorSubCategory(v: String) = _uiState.update { it.copy(editorSubCategory = v) }
    fun updateEditorCarbs(v: String) = _uiState.update { it.copy(editorCarbs = v) }
    fun updateEditorFat(v: String) = _uiState.update { it.copy(editorFat = v, editorECarbsRule = it.editorECarbsRule.copy(manualGrams = null)) }
    fun updateEditorProtein(v: String) = _uiState.update { it.copy(editorProtein = v, editorECarbsRule = it.editorECarbsRule.copy(manualGrams = null)) }
    fun updateEditorEnergy(v: String) = _uiState.update { it.copy(editorEnergy = v) }
    // A fixed eCarbs amount is for the saved amount, so a new amount or unit clears it
    fun updateEditorPortion(v: String) = _uiState.update { it.copy(editorPortion = v, editorECarbsRule = it.editorECarbsRule.copy(manualGrams = null)) }
    fun updateEditorUnit(v: String) = _uiState.update { it.copy(editorUnit = v, editorECarbsRule = it.editorECarbsRule.copy(manualGrams = null)) }
    fun updateEditorAskAmount(v: Boolean) = _uiState.update { it.copy(editorAskAmount = v) }
    fun updateEditorFavourite(v: Boolean) = _uiState.update { it.copy(editorFavourite = v) }
    fun updateEditorECarbsEnabled(v: Boolean) = _uiState.update { it.copy(editorUseECarbs = v) }
    fun updateEditorECarbsRule(v: FoodECarbsRule) = _uiState.update { it.copy(editorECarbsRule = v) }

    /**
     * Send the editor's food to the master, which stores it and shares it through Nightscout. On the master this runs
     * on the phone, on a client it is a round trip. The editor closes when the master stored the food: on a client the
     * food then comes back through Nightscout. Saving the editor is the confirmation, so no dialog asks again.
     */
    fun saveFood() {
        _uiState.update { it.copy(editorSaveAttempted = true) }
        val state = uiState.value
        val name = state.editorName.trim()
        if (!state.editorCanSave || !state.editAllowed || state.editorSaving) return

        val edited = state.editorFood
        val action = BatchAction.FoodSave(
            food = edited?.let { BatchAction.Remove.Ref(nsId = it.ids.nightscoutId, localId = it.id) },
            name = name,
            category = state.editorCategory.trim().ifBlank { null },
            subCategory = state.editorSubCategory.trim().ifBlank { null },
            portion = state.editorPortion.toDouble(),
            unit = state.editorUnitOrDefault,
            askAmount = state.editorAskAmount,
            carbs = state.editorCarbs.toIntOrNull() ?: 0,
            fat = state.editorFat.toIntOrNull(),
            protein = state.editorProtein.toIntOrNull(),
            energy = state.editorEnergy.toIntOrNull(),
            eCarbsRule = state.editorECarbsRule.takeIf { state.editorUseECarbs },
        )
        val label = rh.gs(if (edited != null) CoreUiStrings.edit_food else CoreUiStrings.add_food)
        _uiState.update { it.copy(editorSaving = true, editorSaveFailed = false) }
        viewModelScope.launch {
            try {
                // The editor stays open when the master did not take the food, so the input is not lost. The master's
                // answer says why.
                when (val prepared = batchExecutor.prepare(listOf(action), Sources.Food, label)) {
                    is ActionProgress.Prepared -> when (val committed = batchExecutor.commit(prepared.id, Sources.Food, label)) {
                        ActionProgress.Applied     -> onSaved(state, name)
                        is ActionProgress.Rejected -> showActionFailure(committed, label, rh, rxBus, config)
                        else                       -> Unit // Unconfirmed: the round-trip modal tells the user
                    }

                    is ActionProgress.Rejected -> showActionFailure(prepared, label, rh, rxBus, config)
                    else                       -> Unit
                }
            } catch (e: Exception) {
                aapsLogger.error(LTag.UI, "Failed to save food", e)
                _uiState.update { it.copy(editorSaveFailed = true) }
            } finally {
                _uiState.update { it.copy(editorSaving = false) }
            }
        }
    }

    /**
     * The master stored the food. A new food gets its id only when it is in the database here (on a client it comes
     * back through Nightscout), so its star waits for it.
     */
    private fun onSaved(state: FoodManagementUiState, name: String) {
        // A fixed amount belongs to one food, so it is not carried to the next one
        state.editorECarbsRule.takeIf { state.editorUseECarbs }
            ?.let { preferences.put(StringNonKey.FoodLastECarbsRule, it.copy(manualGrams = null).toJsonString()) }
        val edited = state.editorFood
        if (edited != null) {
            if (state.editorFavourite != (edited.id in uiState.value.favouriteIds)) setFavourite(edited.id, state.editorFavourite)
        } else if (state.editorFavourite) pendingFavourite = PendingFavourite(name, uiState.value.foods.map { it.id }.toSet())
        _uiState.update { it.copy(showEditor = false) }
        loadData()
    }

    /** Ask the master to remove the food in the editor. It describes the removal, and the user confirms it. */
    fun deleteAndCloseEditor() {
        val state = uiState.value
        val food = state.editorFood ?: return
        if (!state.editAllowed) return
        BatchAction.Remove.of(BatchAction.Remove.Kind.FOOD, listOf(food))?.let { removal.request(listOf(it)) }
        closeEditor()
    }
}

@Immutable
data class FoodManagementUiState(
    val foods: List<FD> = emptyList(),
    val isLoading: Boolean = true,
    // Filters
    val searchQuery: String = "",
    val filterCategory: String? = null,
    val filterSubCategory: String? = null,
    val favouriteIds: Set<Long> = emptySet(),
    val showFavouritesOnly: Boolean = false,
    val allCategories: List<String> = emptyList(),
    val allSubCategories: List<String> = emptyList(),
    // Editor
    val showEditor: Boolean = false,
    val editorFood: FD? = null,
    val editorName: String = "",
    val editorCategory: String = "",
    val editorSubCategory: String = "",
    val editorPortion: String = "100",
    val editorUnit: String = "g",
    val editorAskAmount: Boolean = true,
    val editorCarbs: String = "",
    val editorFat: String = "",
    val editorProtein: String = "",
    val editorEnergy: String = "",
    val editorSaveAttempted: Boolean = false,
    // Whether food can be changed here, and why not (null when it can). Closed until the state is known.
    val editAllowed: Boolean = false,
    val readOnlyReason: String? = null,
    val editorSaving: Boolean = false,
    val editorSaveFailed: Boolean = false,
    val editorUseECarbs: Boolean = false,
    val editorECarbsRule: FoodECarbsRule = FoodECarbsRule(),
    val editorFavourite: Boolean = false,
) {
    val editorUnitOrDefault: String get() = editorUnit.trim().ifBlank { "g" }

    val editorPreview: FD get() = FD(
        name = editorName, portion = editorPortion.toDoubleOrNull() ?: 0.0, unit = editorUnitOrDefault, askAmount = editorAskAmount,
        carbs = editorCarbs.toIntOrNull() ?: 0, fat = editorFat.toIntOrNull(), protein = editorProtein.toIntOrNull()
    )

    val editorWeightGrams: Double? get() = editorPortion.toDoubleOrNull()?.let { weightInGrams(it, editorUnitOrDefault) }

    val editorCanSave: Boolean get() {
        val maxNutrient = editorWeightGrams
        fun nutrient(value: String): Boolean =
            value.isBlank() || value.toIntOrNull()?.let { it >= 0 && (maxNutrient == null || it <= maxNutrient) } == true
        val portionValid = editorPortion.toDoubleOrNull()?.let { it.isFinite() && it > 0 } == true
        return editorName.isNotBlank() && portionValid && nutrient(editorCarbs) &&
            nutrient(editorFat) && nutrient(editorProtein) &&
            (editorEnergy.isBlank() || editorEnergy.toIntOrNull()?.let { it >= 0 } == true) &&
            (!editorUseECarbs || (editorECarbsRule.isValid && editorPreview.canUse(editorECarbsRule)))
    }
}
