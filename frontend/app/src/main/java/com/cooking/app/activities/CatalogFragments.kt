package com.cooking.app.activities

import android.os.Bundle
import android.app.DatePickerDialog
import android.os.LocaleList
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.LinearLayout
import android.widget.RatingBar
import android.widget.ScrollView
import android.widget.ImageView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import androidx.core.view.updatePadding
import com.google.android.material.textfield.TextInputEditText
import java.text.Normalizer
import java.util.Calendar
import java.util.Locale
import java.util.UUID
import androidx.core.widget.doAfterTextChanged
import androidx.fragment.app.viewModels
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.cooking.app.R
import com.cooking.app.adapters.RecipeAdapter
import com.cooking.app.models.Category
import com.cooking.app.models.Filters
import com.cooking.app.models.Recipe
import com.cooking.app.models.RecipeQuestion
import com.cooking.app.models.RecipeChatTurn
import com.cooking.app.models.RecipeReference
import com.cooking.app.models.RecipeSuggestions
import com.cooking.app.models.RecipeSearchFilters
import com.cooking.app.models.Review
import com.cooking.app.repositories.FridgeItem
import com.cooking.app.repositories.FridgeStore
import com.cooking.app.viewmodels.ScreenState
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay

abstract class CatalogFragment : PageFragment() {
    protected val state by viewModels<ScreenState>()
    protected var categories = listOf<Category>()

    protected fun recipes(parent: LinearLayout, data: List<Recipe>, display: String, mode: String, refresh: () -> Unit) {
        val list = RecyclerView(requireContext()).apply {
            isNestedScrollingEnabled = false
            layoutManager = when (display) {
                "grid" -> GridLayoutManager(requireContext(), 2)
                "hero", "strip" -> LinearLayoutManager(requireContext(), RecyclerView.HORIZONTAL, false)
                else -> LinearLayoutManager(requireContext())
            }
            adapter = RecipeAdapter(data, mode, display,
                { go(R.id.recipe, "id" to it.id) },
                { recipe, button ->
                    work(button, progress = false) {
                        if (recipe.favorite) api.unfavorite(recipe.id) else api.favorite(recipe.id)
                        refresh()
                    }
                },
                { recipe, button ->
                    if (mode == "cooked") showReview(recipe, button, refresh)
                    else go(R.id.cook, "id" to (recipe.copyId ?: recipe.id), "editing" to true)
                })
        }
        parent.add(list, 8)
    }

    private fun showReview(recipe: Recipe, button: View, refresh: () -> Unit) {
        work(button) {
            val current = api.recipe(recipe.id).myReview
            val form = column().apply { setPadding(dp(18), dp(8), dp(18), dp(16)) }
            val stars = RatingBar(requireContext()).apply {
                numStars = 5
                stepSize = 1f
                rating = (current?.rating ?: 0).toFloat()
                contentDescription = "Điểm đánh giá từ 1 đến 5 sao"
                layoutParams = LinearLayout.LayoutParams(-2, -2)
            }
            form.addView(stars)
            val reviewError = text("", 14, tint = R.color.error).apply { isVisible = false }
            form.add(reviewError, 6)
            val dialog = MaterialAlertDialogBuilder(requireContext()).setTitle("Đánh giá ${recipe.title}")
                .setView(form).setNegativeButton("Hủy", null).setPositiveButton("Gửi", null).show()
            val submit = dialog.getButton(android.content.DialogInterface.BUTTON_POSITIVE)
            submit.setOnClickListener {
                val rating = stars.rating.toInt()
                if (rating == 0) {
                    reviewError.showError("Chọn ít nhất 1 sao")
                    return@setOnClickListener
                }
                reviewError.showError("")
                work(submit, progress = false, error = { reviewError.showError(it) }) {
                    api.review(recipe.id, Review(rating))
                    dialog.dismiss()
                    info("Đã lưu đánh giá")
                    refresh()
                }
            }
        }
    }

    protected fun filterDialog(selected: Filters, apply: (Filters) -> Unit) {
        val dialog = BottomSheetDialog(requireContext())
        val content = column().apply { setPadding(dp(18), dp(12), dp(18), dp(18)) }
        val scroll = android.widget.ScrollView(requireContext()).apply { addView(content) }
        dialog.setContentView(scroll)
        title("Bộ lọc", content, 24)
        var category = selected.category
        var difficulty = selected.difficulty
        var times = selected.min to selected.max
        title("Loại món ăn", content, 16)
        choices(content, listOf(null to "Tất cả") + categories.map { it.id to it.name }, category) { category = it }
        title("Thời gian nấu", content, 16)
        choices(content, listOf((null to null) to "Tất cả", (null to 14) to "Dưới 15 phút",
            (15 to 30) to "15–30 phút", (31 to 45) to "31–45 phút", (46 to null) to "Trên 45 phút"), times) { times = it }
        title("Độ khó", content, 16)
        choices(content, listOf(null to "Tất cả", "Dễ" to "Dễ", "Trung bình" to "Trung bình", "Khó" to "Khó"),
            difficulty) { difficulty = it }
        content.add(action("Áp dụng", orange = true) {
            dialog.dismiss()
            apply(Filters(category, difficulty, times.first, times.second))
        }, 12)
        dialog.show()
    }

    private fun <T> choices(parent: LinearLayout, options: List<Pair<T, String>>, selected: T, update: (T) -> Unit) {
        val group = ChipGroup(requireContext()).apply {
            isSingleSelection = true
            isSelectionRequired = true
        }
        for ((value, label) in options) {
            group.addView(Chip(requireContext()).apply {
                id = View.generateViewId()
                text = label
                isCheckable = true
                isChecked = value == selected
                setOnCheckedChangeListener { _, checked -> if (checked) update(value) }
            })
        }
        parent.add(group, 4)
    }
}

class DiscoverFragment : CatalogFragment() {
    private val fridgePermission = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestPermission()
    ) { if (it) com.cooking.app.utils.FridgeReminder(requireContext()).schedule() }
    private var suggestionSheet: BottomSheetDialog? = null
    private val chatTurns = mutableListOf<Pair<String, RecipeSuggestions>>()
    private var chatDraft = ""

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        toolbar.isVisible = false
        view.findViewById<View>(R.id.recipe_chat_fab).apply {
            isVisible = true
            setOnClickListener { showSuggestionChat() }
        }
        androidx.navigation.fragment.NavHostFragment.findNavController(this).currentBackStackEntry?.savedStateHandle
            ?.let { state ->
                val key = com.cooking.app.MainActivity.OPEN_FRIDGE
                state.getLiveData<Boolean>(key).observe(viewLifecycleOwner) { open ->
                    if (open == true) {
                        state[key] = false
                        work(progress = false) { openHomeFridge() }
                    }
                }
            }
        view.findViewById<View>(R.id.scroll).updatePadding(bottom = dp(76))
        loadOrRetry { refresh() }
    }

    override fun onResume() {
        super.onResume()
        val position = state.chatReturnPosition ?: return
        view?.post {
            if (isResumed && state.chatReturnPosition != null) {
                state.chatReturnPosition = null
                showSuggestionChat(restoreScroll = position)
            }
        }
    }

    override fun onDestroyView() {
        suggestionSheet?.dismiss()
        super.onDestroyView()
    }

    private suspend fun refresh() {
        categories = api.categories()
        val featured = repo.recipes(sort = "featured")
        val newest = repo.recipes()
        val suggested = repo.recipes(sort = "recommended")
        body.removeAllViews()
        val masthead = row()
        masthead.weighted(text("Bếp Nhà", 36, tint = R.color.forest).apply {
            typeface = android.graphics.Typeface.create("serif", android.graphics.Typeface.NORMAL)
        })
        masthead.addView(ImageView(requireContext()).apply {
            setImageResource(R.drawable.ic_pot)
            background = box(R.color.moss, 16)
            setPadding(dp(10), dp(10), dp(10), dp(10))
        }, LinearLayout.LayoutParams(dp(48), dp(48)))
        body.add(masthead, 4)
        val searchBar = row().apply {
            background = box(R.color.paper, 22)
            clipToOutline = true
            setPadding(dp(4), dp(3), dp(4), dp(3))
        }
        val search = text("Tìm công thức", 15, tint = R.color.forest).apply {
            gravity = Gravity.CENTER_VERTICAL
            minHeight = dp(48)
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            setPadding(dp(10), 0, dp(4), 0)
            setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.ic_search, 0, 0, 0)
            compoundDrawablePadding = dp(8)
            val selectable = android.util.TypedValue()
            requireContext().theme.resolveAttribute(android.R.attr.selectableItemBackground, selectable, true)
            foreground = androidx.core.content.ContextCompat.getDrawable(requireContext(), selectable.resourceId)
            isFocusable = true
            setOnClickListener { go(R.id.search, "focus" to true) }
        }
        searchBar.weighted(search)
        fun searchShortcut(drawable: Int, label: String, click: (View) -> Unit) =
            icon(drawable, label, click).apply {
                background = android.graphics.drawable.RippleDrawable(
                    android.content.res.ColorStateList.valueOf(0x2235614B), box(R.color.moss, 15), null)
                layoutParams = LinearLayout.LayoutParams(dp(48), dp(48)).apply { marginStart = dp(4) }
            }
        searchBar.addView(searchShortcut(R.drawable.ic_filter, "Mở bộ lọc") {
            filterDialog(Filters()) { go(R.id.search, "category" to it.category, "difficulty" to it.difficulty,
                "min" to it.min, "max" to it.max) }
        })
        val shortcuts = row()
        shortcuts.weighted(searchBar)
        shortcuts.addView(action("Tủ lạnh") { button ->
            work(button, progress = false) { openHomeFridge() }
        }.apply {
            setIconResource(R.drawable.ic_fridge)
            val green = android.content.res.ColorStateList.valueOf(color(R.color.forest))
            setTextColor(green)
            iconTint = green
            backgroundTintList = android.content.res.ColorStateList.valueOf(color(R.color.moss))
            iconGravity = com.google.android.material.button.MaterialButton.ICON_GRAVITY_TEXT_START
            iconSize = dp(20)
            iconPadding = dp(5)
            cornerRadius = dp(19)
            insetTop = 0
            insetBottom = 0
            maxLines = 1
            setPadding(dp(10), 0, dp(12), 0)
        }, LinearLayout.LayoutParams(-2, dp(54)).apply { marginStart = dp(8) })
        body.add(shortcuts, 12)
        val lead = featured.ifEmpty { newest }.take(6)
        if (lead.isNotEmpty()) section(if (featured.isEmpty()) "Món mới trong bếp" else "Món nổi bật", lead, "hero")
        title("Danh mục", size = 21)
        val group = ChipGroup(requireContext())
        for (category in categories) {
            group.addView(Chip(requireContext()).apply {
                val emoji = when (category.slug) {
                    "mon-sang" -> "🍳"; "mon-chinh" -> "🍛"; "mon-canh" -> "🍲"
                    "mon-an-vat" -> "🥜"; "do-uong" -> "🍹"; "mon-chay" -> "🥬"; else -> "🍮"
                }
                text = "$emoji  ${category.name}"
                chipBackgroundColor = android.content.res.ColorStateList.valueOf(color(R.color.moss))
                chipStrokeWidth = 0f
                setOnClickListener { go(R.id.search, "category" to category.id) }
            })
        }
        body.add(group, 2)
        val more = newest.filterNot { item -> lead.any { it.id == item.id } }
        if (more.isNotEmpty()) section("Món ăn mới", more, "strip")
        if (suggested.isNotEmpty()) section("Gợi ý cho bạn", suggested, "strip")
    }

    private fun section(label: String, data: List<Recipe>, display: String) {
        title(label, size = 20)
        if (data.isEmpty()) empty("Chưa có công thức.")
        else recipes(body, data.take(10), display, "catalog") { work { refresh() } }
    }

    private suspend fun fridgeStore() = FridgeStore(requireContext(), repo.fridgeUserId())

    private suspend fun openHomeFridge() {
        showFridge(fridgeStore()) { urgent -> showSuggestionChat(useFridge = true, urgent = urgent) }
    }

    private fun showFridge(store: FridgeStore, suggest: (Boolean) -> Unit) {
        val dialog = BottomSheetDialog(requireContext())
        val panel = column().apply {
            background = box(R.color.cream, 26)
            setPadding(dp(18), dp(10), dp(18), dp(14))
        }
        val heading = row()
        heading.weighted(text("Tủ lạnh của tôi", 24, true, R.color.forest))
        val add = icon(R.drawable.ic_add, "Thêm nguyên liệu") {}
        heading.addView(add)
        heading.addView(icon(R.drawable.ic_chat_close, "Đóng tủ lạnh") { dialog.dismiss() })
        panel.add(heading)
        val list = column()
        panel.add(object : ScrollView(requireContext()) {
            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                val limit = (resources.displayMetrics.heightPixels * 0.70f).toInt()
                val available = if (View.MeasureSpec.getMode(heightMeasureSpec) == View.MeasureSpec.UNSPECIFIED) limit
                    else minOf(limit, View.MeasureSpec.getSize(heightMeasureSpec))
                super.onMeasure(widthMeasureSpec, View.MeasureSpec.makeMeasureSpec(available, View.MeasureSpec.AT_MOST))
            }
        }.apply { addView(list) })
        dialog.setContentView(panel)
        dialog.behavior.state = BottomSheetBehavior.STATE_EXPANDED
        dialog.behavior.skipCollapsed = true

        fun render() {
            list.removeAllViews()
            val items = store.load().sortedBy { it.expiresOn ?: Int.MAX_VALUE }
            val today = FridgeStore.today()
            val (expired, usable) = items.partition { it.expiresOn != null && it.expiresOn < today }
            val (urgent, rest) = usable.partition {
                it.expiresOn?.let { date -> FridgeStore.daysUntil(date) in 0..2 } == true
            }
            add.isEnabled = items.size < FridgeStore.CAPACITY

            fun group(label: String, entries: List<FridgeItem>, fill: Int, accent: Int = R.color.forest) {
                if (entries.isEmpty()) return
                list.add(text(label, 15, true, accent), 14)
                val card = column().apply {
                    background = box(fill, 18)
                    setPadding(dp(12), dp(3), dp(8), dp(3))
                }
                entries.forEachIndexed { index, item ->
                    if (index > 0) card.addView(View(requireContext()).apply {
                        setBackgroundColor(color(R.color.line))
                        layoutParams = LinearLayout.LayoutParams(-1, dp(1))
                    })
                    val date = item.expiresOn
                    val days = date?.let { FridgeStore.daysUntil(it) }
                    val status = when {
                        date == null -> "Chưa đặt hạn dùng"
                        days == 0L -> "Đến hạn hôm nay"
                        days != null && days < 0 -> FridgeStore.dateLabel(date)
                        else -> "Còn $days ngày · ${FridgeStore.dateLabel(date)}"
                    }
                    val details = column()
                    details.add(text(item.name, 15, true, R.color.forest))
                    details.add(text(status, 12, tint = if (accent == R.color.error) accent else R.color.muted), 2)
                    val entry = row()
                    entry.weighted(details)
                    entry.addView(icon(R.drawable.ic_more, "Tùy chọn ${item.name}") { anchor ->
                        androidx.appcompat.widget.PopupMenu(requireContext(), anchor).apply {
                            menu.add(0, 1, 0, "Sửa")
                            menu.add(0, 2, 1, "Xóa")
                            setOnMenuItemClickListener {
                                if (it.itemId == 1) editFridgeItem(store, item, ::render)
                                else MaterialAlertDialogBuilder(requireContext())
                                    .setMessage("Xóa ${item.name} khỏi tủ lạnh?")
                                    .setNegativeButton("Hủy", null)
                                    .setPositiveButton("Xóa") { _, _ ->
                                        store.save(store.load().filterNot { it.id == item.id })
                                        render()
                                    }.show()
                                true
                            }
                            show()
                        }
                    }.apply { background = null })
                    card.add(entry)
                }
                list.add(card, 6)
            }

            if (items.isEmpty()) {
                list.add(text("Tủ lạnh chưa có nguyên liệu.", tint = R.color.muted), 12)
                list.add(action("Thêm nguyên liệu") { editFridgeItem(store, null, ::render) }, 8)
            }
            group("Sắp đến hạn", urgent, R.color.moss)
            if (urgent.isNotEmpty()) list.add(action("Nấu với đồ sắp hết hạn") { dialog.dismiss(); suggest(true) }, 6)
            group("Còn hạn", rest.filter { it.expiresOn != null }, R.color.paper)
            group("Chưa đặt hạn", rest.filter { it.expiresOn == null }, R.color.paper)
            group("Đã quá hạn", expired, R.color.peach, R.color.error)
            if (!add.isEnabled) list.add(text("Tủ lạnh đã đủ ${FridgeStore.CAPACITY} nguyên liệu.", 13), 8)
            if (usable.isNotEmpty()) list.add(link("Gợi ý món từ tủ lạnh") { dialog.dismiss(); suggest(false) }, 8)
            if (android.os.Build.VERSION.SDK_INT >= 33 &&
                androidx.core.content.ContextCompat.checkSelfPermission(requireContext(),
                    android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                list.add(link("Bật thông báo hạn dùng") {
                    fridgePermission.launch(android.Manifest.permission.POST_NOTIFICATIONS)
                }, 4)
            }
        }

        add.setOnClickListener { editFridgeItem(store, null, ::render) }
        render()
        dialog.show()
    }

    private fun editFridgeItem(store: FridgeStore, item: FridgeItem?, changed: () -> Unit) {
        val area = column().apply { setPadding(dp(20), 0, dp(20), dp(8)) }
        val name = field(area, "Tên nguyên liệu", item?.name.orEmpty(), limit = 80)
        var date = item?.expiresOn
        fun dateText() = date?.let { "Hạn dùng: ${FridgeStore.dateLabel(it)}" } ?: "Chọn hạn dùng"
        val picker = link(dateText()) { view ->
            val chosen = Calendar.getInstance()
            date?.let { chosen.set(it / 10000, it / 100 % 100 - 1, it % 100) }
            DatePickerDialog(requireContext(), { _, year, month, day ->
                date = year * 10000 + (month + 1) * 100 + day
                (view as android.widget.TextView).text = dateText()
            }, chosen.get(Calendar.YEAR), chosen.get(Calendar.MONTH), chosen.get(Calendar.DAY_OF_MONTH)).show()
        }
        area.add(picker, 4)
        area.add(link("Bỏ hạn dùng") { date = null; picker.text = dateText() }, 2)
        val dialog = MaterialAlertDialogBuilder(requireContext())
            .setTitle(if (item == null) "Thêm vào tủ lạnh" else "Sửa nguyên liệu")
            .setView(area).setNegativeButton("Hủy", null).setPositiveButton("Lưu", null).show()
        dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val value = name.value().trim()
            val all = store.load()
            if (value.isBlank() || all.any { it.id != item?.id && it.name.equals(value, ignoreCase = true) }) {
                name.error = if (value.isBlank()) "Nhập tên nguyên liệu" else "Nguyên liệu đã có trong tủ"
                return@setOnClickListener
            }
            if (item == null && all.size >= FridgeStore.CAPACITY) {
                name.error = "Tủ lạnh đã đủ ${FridgeStore.CAPACITY} nguyên liệu"
                return@setOnClickListener
            }
            val updated = FridgeItem(item?.id ?: UUID.randomUUID().toString(), value, date)
            store.save(all.filterNot { it.id == updated.id } + updated)
            dialog.dismiss()
            changed()
        }
    }

    private fun showSuggestionChat(useFridge: Boolean = false, restoreScroll: Int? = null, urgent: Boolean = false) {
        if (suggestionSheet?.isShowing == true) return
        val dialog = BottomSheetDialog(requireContext())
        suggestionSheet = dialog
        val panel = column().apply {
            setPadding(dp(16), dp(10), dp(16), dp(12))
            background = box(R.color.cream, 24)
            isFocusableInTouchMode = true
        }
        val heading = row()
        val avatar = ImageView(requireContext()).apply {
            setImageResource(R.drawable.ic_chat)
            background = box(R.color.forest, 20)
            setPadding(dp(10), dp(10), dp(10), dp(10))
            layoutParams = LinearLayout.LayoutParams(dp(40), dp(40))
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        heading.addView(avatar)
        heading.weighted(text("Hỏi Bếp Nhà", 20, bold = true, tint = R.color.forest), 10)
        heading.addView(icon(R.drawable.ic_chat_close, "Đóng chat") { dialog.dismiss() })
        panel.add(heading)
        fun currentFilters(): RecipeSearchFilters {
            val last = chatTurns.lastOrNull()?.second ?: return RecipeSearchFilters(emptyList(), emptyList(), null)
            return last.filters ?: chatTurns.asReversed().firstOrNull { (_, answer) ->
                answer.filters != null && answer.context.ingredients == last.context.ingredients &&
                    answer.context.excluded == last.context.excluded && answer.context.maxMinutes == last.context.maxMinutes
            }?.second?.filters ?: RecipeSearchFilters(last.context.ingredients.orEmpty(),
                last.context.excluded.orEmpty(), last.context.maxMinutes)
        }
        val filtersBar = row()
        val filterScroll = android.widget.HorizontalScrollView(requireContext()).apply {
            isHorizontalScrollBarEnabled = false
            addView(filtersBar)
        }
        var editFilters: () -> Unit = {}
        var filtersEnabled = true
        fun renderFilters() {
            val filters = currentFilters()
            val available = filters.available
            val excluded = filters.excluded
            val labels = listOf(
                (available.firstOrNull()?.let { first -> if (available.size > 1) "$first +${available.size - 1}" else first }
                    ?: "+ Nguyên liệu") to "Sửa nguyên liệu đang có: ${available.joinToString()}",
                (excluded.firstOrNull()?.let { first -> "Tránh $first" + if (excluded.size > 1) " +${excluded.size - 1}" else "" }
                    ?: "+ Món cần tránh") to "Sửa nguyên liệu muốn tránh: ${excluded.joinToString()}",
                (filters.maxMinutes?.let { "≤ $it phút" } ?: "Thời gian") to "Sửa thời gian nấu"
            )
            filtersBar.removeAllViews()
            for ((index, pair) in labels.withIndex()) {
                val (label, description) = pair
                filtersBar.addView(Chip(requireContext()).apply {
                    text = label
                    maxWidth = dp(168)
                    ellipsize = android.text.TextUtils.TruncateAt.END
                    contentDescription = description
                    isEnabled = filtersEnabled
                    chipBackgroundColor = android.content.res.ColorStateList.valueOf(color(R.color.moss))
                    chipStrokeWidth = 0f
                    setOnClickListener { editFilters() }
                }, LinearLayout.LayoutParams(-2, -2).apply { if (index > 0) marginStart = dp(5) })
            }
        }
        renderFilters()
        panel.add(filterScroll, 4)

        val transcript = column()
        val scroll = ScrollView(requireContext()).apply {
            isFillViewport = true
            addView(transcript)
        }
        panel.addView(scroll, LinearLayout.LayoutParams(-1, dp(0), 1f).apply { topMargin = dp(8) })
        fun bubble(message: String, user: Boolean = false): View {
            val item = text(message, 15, tint = if (user) android.R.color.white else R.color.ink).apply {
                val corner = dp(17).toFloat()
                val tail = dp(5).toFloat()
                background = android.graphics.drawable.GradientDrawable().apply {
                    setColor(color(if (user) R.color.forest else R.color.moss))
                    cornerRadii = if (user) floatArrayOf(corner, corner, corner, corner, tail, tail, corner, corner)
                        else floatArrayOf(corner, corner, corner, corner, corner, corner, tail, tail)
                }
                maxWidth = (resources.displayMetrics.widthPixels * 0.79f).toInt()
                setPadding(dp(13), dp(9), dp(13), dp(9))
            }
            transcript.addView(item, LinearLayout.LayoutParams(-2, -2).apply {
                gravity = if (user) Gravity.END else Gravity.START
                topMargin = dp(9)
                marginStart = if (user) dp(28) else 0
                marginEnd = if (user) 0 else dp(28)
            })
            return item
        }
        fun scrollToLatest() {
            scroll.post { scroll.scrollTo(0, transcript.height) }
        }
        fun openRecipe(id: Long) {
            state.chatReturnPosition = scroll.scrollY
            dialog.dismiss()
            go(R.id.recipe, "id" to id)
        }
        fun renderAnswer(answer: RecipeSuggestions) {
            bubble(answer.reply)
            answer.recipeId?.let { recipeId ->
                transcript.add(link("Mở công thức đầy đủ") {
                    openRecipe(recipeId)
                }, 4)
            }
            for (recipe in answer.recipes) {
                val card = row().apply {
                    background = box(R.color.paper, 16).apply { setStroke(dp(1), color(R.color.line)) }
                    setPadding(dp(8), dp(8), dp(10), dp(8))
                    isFocusable = true
                    setOnClickListener {
                        openRecipe(recipe.id)
                    }
                }
                val photo = ImageView(requireContext()).apply {
                    layoutParams = LinearLayout.LayoutParams(dp(68), dp(68))
                    background = box(R.color.moss, 10)
                    clipToOutline = true
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                }
                loadPhoto(photo, recipe.imageUrl)
                card.addView(photo)
                val details = column()
                details.add(text(recipe.title, 15, bold = true, tint = R.color.forest).apply {
                    maxLines = 2
                    ellipsize = android.text.TextUtils.TruncateAt.END
                })
                details.add(text("${recipe.cookMinutes} phút", 13, tint = R.color.muted), 3)
                if (recipe.available.isNotEmpty()) {
                    details.add(text("Dùng: ${recipe.available.joinToString()}", 12, tint = R.color.muted), 2)
                }
                val complete = recipe.missing.isEmpty()
                details.addView(text(if (complete) "Đủ nguyên liệu" else "Cần thêm ${recipe.missing.size} nguyên liệu",
                    12, true, if (complete) R.color.forest else R.color.orange).apply {
                    background = box(if (complete) R.color.moss else R.color.peach, 8)
                    setPadding(dp(7), dp(3), dp(7), dp(3))
                }, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(4) })
                if (!complete) details.add(text(recipe.missing.joinToString(), 12, tint = R.color.muted).apply {
                    maxLines = 2
                    ellipsize = android.text.TextUtils.TruncateAt.END
                }, 2)
                card.weighted(details, 10)
                card.addView(text("›", 22, tint = R.color.forest).apply {
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                })
                transcript.addView(card, LinearLayout.LayoutParams(-1, -2).apply {
                    topMargin = dp(5)
                    marginEnd = dp(28)
                })
            }
        }
        bubble("Chào bạn! Hôm nay bạn đang thèm món gì?")
        for ((question, answer) in chatTurns) {
            bubble(question, user = true)
            renderAnswer(answer)
        }
        val composer = row().apply {
            background = box(R.color.moss, 26)
            setPadding(dp(4), dp(4), dp(4), dp(4))
        }
        val input = TextInputEditText(requireContext()).apply {
            hint = "Nhắn cho Bếp Nhà…"
            setText(chatDraft)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            filters = arrayOf(android.text.InputFilter.LengthFilter(250))
            background = box(R.color.paper, 25)
            setPadding(dp(15), dp(10), dp(15), dp(10))
            minHeight = dp(48)
            textSize = 15f
            setSingleLine(true)
            imeHintLocales = LocaleList.forLanguageTags("vi-VN")
            imeOptions = EditorInfo.IME_ACTION_SEND
        }
        val submit = icon(R.drawable.ic_chat_send, "Gửi tin nhắn") {}.apply {
            background = box(R.color.forest, 24)
        }
        composer.weighted(input)
        composer.addView(submit, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(4) })
        val shortcuts = ChipGroup(requireContext())
        fun quickReplies(answer: RecipeSuggestions?) {
            shortcuts.removeAllViews()
            val choices = when {
                answer == null -> listOf("Món bò" to "Tôi thích bò", "Món trong 20 phút" to "Gợi ý món trong 20 phút")
                answer.recipes.isNotEmpty() -> listOf("Nấu món đầu" to "Món đầu nấu thế nào?", "Món khác" to "Gợi ý món khác")
                else -> emptyList()
            }
            for ((label, prompt) in choices) shortcuts.addView(Chip(requireContext()).apply {
                text = label
                setOnClickListener {
                    input.setText(prompt)
                    submit.performClick()
                }
            })
            shortcuts.isVisible = choices.isNotEmpty()
        }
        quickReplies(chatTurns.lastOrNull()?.second)
        val status = text("", 13, tint = R.color.error).apply {
            isVisible = false
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        panel.add(shortcuts, 3)
        panel.add(status, 2)
        panel.add(composer, 6)
        var job: Job? = null
        var pendingQuestion: String? = null
        var fridgeLoading = false
        fun updateComposer() {
            val ready = pendingQuestion == null && !fridgeLoading
            submit.isEnabled = ready && input.value().isNotBlank()
            filtersEnabled = ready
            for (index in 0 until filtersBar.childCount) filtersBar.getChildAt(index).isEnabled = ready
            submit.alpha = if (submit.isEnabled) 1f else 0.45f
        }
        input.doAfterTextChanged { updateComposer() }
        updateComposer()
        fun sendQuestion(question: String, filters: RecipeSearchFilters? = null) {
            if (pendingQuestion != null || question.isBlank() || !dialog.isShowing) return
            shortcuts.isVisible = false
            status.showError("")
            pendingQuestion = question
            val questionBubble = bubble(question, user = true)
            val typing = bubble("Đang trả lời…").apply {
                accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
            }
            if (input.value().trim() == question) input.text?.clear()
            updateComposer()
            scrollToLatest()
            job = work(progress = false, error = { message ->
                status.showError(message)
                transcript.removeView(typing)
                transcript.removeView(questionBubble)
                pendingQuestion = null
                if (filters == null && input.value().isBlank()) input.setText(question)
                updateComposer()
            }) {
                val history = chatTurns.takeLast(8).map { (message, previous) ->
                    RecipeChatTurn(message, previous.reply,
                        previous.recipes.map { RecipeReference(it.id, it.title) }, previous.recipeId)
                }
                val answer = api.suggestRecipes(RecipeQuestion(question, chatTurns.lastOrNull()?.second?.context, history, filters))
                chatTurns.add(question to answer)
                if (chatTurns.size > 12) chatTurns.removeAt(0)
                pendingQuestion = null
                status.showError("")
                updateComposer()
                transcript.removeView(typing)
                renderFilters()
                renderAnswer(answer)
                quickReplies(answer)
                scrollToLatest()
            }
        }
        fun suggestFromFridge(question: String, prioritizeExpiry: Boolean = false) {
            if (fridgeLoading || pendingQuestion != null) return
            fridgeLoading = true
            updateComposer()
            work(progress = false, error = { message ->
                fridgeLoading = false
                updateComposer()
                status.showError(message)
            }) {
                val items = fridgeStore().load()
                fridgeLoading = false
                updateComposer()
                val today = FridgeStore.today()
                val (expired, usable) = items.partition { it.expiresOn != null && it.expiresOn < today }
                val expiring = if (prioritizeExpiry) usable.filter {
                    it.expiresOn?.let { date -> FridgeStore.daysUntil(date) in 0..2 } == true
                }.map { it.name } else emptyList()
                if (prioritizeExpiry && expiring.isEmpty()) {
                    status.showError("Tủ lạnh chưa có nguyên liệu sắp hết hạn.")
                } else if (usable.isEmpty()) {
                    status.showError("Tủ lạnh chưa có nguyên liệu còn hạn. Bạn có thể thêm món trong Tủ lạnh của tôi.")
                } else {
                    sendQuestion(question, RecipeSearchFilters(usable.map { it.name }, expired.map { it.name },
                        currentFilters().maxMinutes, fromFridge = true, expiring = expiring))
                }
            }
        }
        editFilters = {
            showFilterEditor(currentFilters()) { sendQuestion("Tìm món theo điều kiện đã sửa", it) }
        }
        val fridge = icon(R.drawable.ic_fridge, "Tủ lạnh của tôi") {
            work(it, progress = false, error = { status.showError(it) }) {
                showFridge(fridgeStore()) { urgent ->
                    suggestFromFridge(if (urgent) "Nấu với đồ sắp hết hạn" else "Gợi ý món từ tủ lạnh của tôi", urgent)
                }
            }
        }
        heading.addView(fridge, heading.childCount - 1)
        submit.setOnClickListener {
            val question = input.value().trim()
            val folded = Normalizer.normalize(question.lowercase(Locale.ROOT), Normalizer.Form.NFD)
                .replace(Regex("\\p{M}+"), "").replace('đ', 'd')
            if (folded.contains("tu lanh") && Regex("\\b(mon|nau|an gi|lam gi|goi y)\\b").containsMatchIn(folded)) {
                suggestFromFridge(question)
            } else sendQuestion(question)
        }
        input.setOnEditorActionListener { _, id, _ ->
            if (id == EditorInfo.IME_ACTION_SEND) submit.performClick() else false
        }
        dialog.setContentView(panel)
        dialog.setOnDismissListener {
            chatDraft = pendingQuestion ?: input.value()
            job?.cancel()
            suggestionSheet = null
        }
        dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        dialog.behavior.state = BottomSheetBehavior.STATE_EXPANDED
        dialog.behavior.skipCollapsed = true
        val screenHeight = resources.displayMetrics.heightPixels
        val normalHeight = (screenHeight * 0.8f).toInt()
        panel.layoutParams.height = normalHeight
        ViewCompat.setOnApplyWindowInsetsListener(panel) { _, insets ->
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime()).bottom
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            val height = minOf(normalHeight, screenHeight - ime - bars.top - dp(16)).coerceAtLeast(dp(150))
            if (panel.layoutParams.height != height) {
                panel.updateLayoutParams { this.height = height }
                scrollToLatest()
            }
            insets
        }
        panel.requestFocus()
        dialog.show()
        ViewCompat.requestApplyInsets(panel)
        if (restoreScroll != null) scroll.post { scroll.scrollTo(0, restoreScroll) }
        else if (chatTurns.isNotEmpty()) scrollToLatest()
        if (useFridge) suggestFromFridge(if (urgent) "Nấu với đồ sắp hết hạn" else "Gợi ý món từ tủ lạnh của tôi", urgent)
    }

    private fun showFilterEditor(filters: RecipeSearchFilters, apply: (RecipeSearchFilters) -> Unit) {
        val area = column().apply { setPadding(dp(20), 0, dp(20), dp(8)) }
        val available = field(area, "Đang có, cách nhau bằng dấu phẩy", filters.available.joinToString(), lines = 2)
        val excluded = field(area, "Đã hết hoặc muốn tránh", filters.excluded.joinToString(), lines = 2)
        val time = field(area, "Tối đa bao nhiêu phút", filters.maxMinutes?.toString().orEmpty(),
            type = InputType.TYPE_CLASS_NUMBER, limit = 4)
        area.add(text("Để trống thời gian nếu muốn bỏ giới hạn.", 13, tint = R.color.muted), 4)
        val dialog = MaterialAlertDialogBuilder(requireContext()).setTitle("Sửa điều kiện tìm món")
            .setView(ScrollView(requireContext()).apply { addView(area) })
            .setNegativeButton("Hủy", null).setPositiveButton("Tìm món", null).show()
        fun names(input: TextInputEditText): List<String>? {
            val values = input.value().split(',', '\n').map(String::trim).filter(String::isNotEmpty)
                .distinctBy { it.lowercase(Locale.ROOT) }
            if (values.size > 12 || values.any { it.length > 80 }) {
                input.error = "Tối đa 12 nguyên liệu, mỗi tên không quá 80 ký tự"
                return null
            }
            return values
        }
        dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val have = names(available) ?: return@setOnClickListener
            val avoid = names(excluded) ?: return@setOnClickListener
            val minutes = time.value().trim().toIntOrNull()
            if (time.value().isNotBlank() && (minutes == null || minutes !in 0..1440)) {
                time.error = "Nhập số phút từ 0 đến 1440"
                return@setOnClickListener
            }
            dialog.dismiss()
            apply(RecipeSearchFilters(have, avoid, minutes))
        }
    }
}

class SearchFragment : CatalogFragment() {
    private lateinit var results: LinearLayout
    private lateinit var suggestions: ChipGroup
    private lateinit var searchInput: TextInputEditText
    private var ingredientNames: List<String>? = null
    private var loadJob: Job? = null
    private var page = 0
    private var sort = "new"
    private val current = mutableListOf<Recipe>()

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        header("Tìm công thức")
        if (savedInstanceState == null && state.filters == Filters()) {
            val args = arguments
            state.filters = Filters(args?.getInt("category")?.takeIf { it > 0 }, args?.getString("difficulty"),
                args?.getInt("min", -1)?.takeIf { it >= 0 }, args?.getInt("max", -1)?.takeIf { it >= 0 })
        }
        val searchRow = row()
        val searchColumn = column()
        searchRow.weighted(searchColumn)
        val search = field(searchColumn, "Tên món hoặc nguyên liệu", state.query, limit = 120)
        searchInput = search
        search.imeOptions = EditorInfo.IME_ACTION_SEARCH
        searchRow.addView(icon(R.drawable.ic_filter, "Mở bộ lọc") { button ->
            work(button, progress = false) {
                if (categories.isEmpty()) categories = api.categories()
                filterDialog(state.filters) { state.filters = it; request() }
            }
        })
        body.add(searchRow)
        suggestions = ChipGroup(requireContext())
        body.add(suggestions)
        val sortRow = row()
        sortRow.weighted(link("Mới nhất") { sort = "new"; request() })
        sortRow.weighted(link("Nấu nhanh") { sort = "fast"; request() }, 5)
        sortRow.weighted(link("Đánh giá cao") { sort = "popular"; request() }, 5)
        body.add(sortRow, 8)
        results = column()
        body.add(results)
        search.doAfterTextChanged {
            state.query = it?.toString().orEmpty()
            request(debounce = true)
        }
        search.setOnEditorActionListener { _, action, _ ->
            if (action != EditorInfo.IME_ACTION_SEARCH) false else {
                hideKeyboard()
                request()
                true
            }
        }
        if (arguments?.getBoolean("focus") == true && savedInstanceState == null && state.query.isBlank()) {
            search.requestFocus()
            search.post {
                if (search.isAttachedToWindow) (requireContext().getSystemService(android.content.Context.INPUT_METHOD_SERVICE)
                    as android.view.inputmethod.InputMethodManager).showSoftInput(search, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT)
            }
        }
        request()
    }

    private fun fold(value: String): String =
        Normalizer.normalize(value.lowercase(Locale.ROOT), Normalizer.Form.NFD)
            .replace(Regex("\\p{M}+"), "").replace('đ', 'd')

    private fun request(debounce: Boolean = false, append: Boolean = false) {
        loadJob?.cancel()
        loadJob = work(progress = !debounce, error = { message ->
            results.removeAllViews()
            empty(message, results)
            results.add(link("Thử lại") { request() })
        }) {
            if (debounce) delay(300)
            val query = state.query.trim()
            val target = if (append) page + 1 else 0
            if (categories.isEmpty()) categories = api.categories()
            val found = repo.recipes(query = query, filters = state.filters, sort = sort, page = target)
            if (!append) current.clear()
            page = target
            current.addAll(found)
            suggestions.removeAllViews()
            if (query.isNotBlank() && !append) {
                if (ingredientNames == null) ingredientNames = api.ingredients().map { it.name }
                val prefix = fold(query)
                val ingredients = ingredientNames.orEmpty().filter { fold(it).startsWith(prefix) && fold(it) != prefix }
                (ingredients.take(2) + found.map { it.title })
                    .distinct().filter { fold(it) != prefix }.take(3).forEach { label ->
                        suggestions.addView(Chip(requireContext()).apply {
                            text = label
                            setOnClickListener {
                                searchInput.setText(label)
                                searchInput.setSelection(label.length)
                                hideKeyboard()
                            }
                        })
                    }
            }
            results.removeAllViews()
            val active = state.filters
            if (active != Filters()) {
                val caption = listOfNotNull(categories.find { it.id == active.category }?.name, active.difficulty,
                    active.min?.let { "Từ $it phút" }, active.max?.let { "Đến $it phút" }).joinToString("  ·  ")
                results.add(link(if (caption.isBlank()) "Đang lọc · Xóa bộ lọc" else "$caption · Xóa lọc") {
                    state.filters = Filters()
                    request()
                })
            }
            if (current.isEmpty()) empty("Không tìm thấy món phù hợp.", results)
            else recipes(results, current.toList(), "list", "catalog") { request() }
            if (found.size == 24) results.add(link("Xem thêm") { request(append = true) })
        }
    }
}

class FavoritesFragment : CatalogFragment() {
    private lateinit var results: LinearLayout
    private lateinit var tabs: LinearLayout
    private var loadJob: Job? = null

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        header(getString(R.string.app_name), back = false, brand = true)
        state.initializeScope(arguments?.getString("initialScope"))
        title("Sổ công thức", size = 30)
        tabs = row()
        body.add(tabs)
        val search = row()
        val input = column()
        search.weighted(input)
        val query = field(input, "Tìm trong công thức", state.query, limit = 120)
        search.addView(icon(R.drawable.ic_filter, "Mở bộ lọc") { button ->
            work(button, progress = false) {
                if (categories.isEmpty()) categories = api.categories()
                filterDialog(state.filters) { state.filters = it; refresh() }
            }
        })
        body.add(search, 4)
        results = column()
        body.add(results)
        query.doAfterTextChanged { state.query = it?.toString().orEmpty(); refresh(debounce = true) }
        refresh()
    }

    private fun refresh(debounce: Boolean = false, page: Int = 0, previous: List<Recipe> = emptyList()) {
        tabs.removeAllViews()
        listOf("favorites" to "Món yêu thích", "cooked" to "Đã thực hiện").forEachIndexed { index, (scope, label) ->
            val button = if (state.scope == scope) action(label, orange = true) {} else link(label) { state.scope = scope; refresh() }
            tabs.weighted(button, if (index == 0) 0 else 7)
        }
        loadJob?.cancel()
        loadJob = work(progress = !debounce, error = { message ->
            results.removeAllViews()
            empty(message, results)
            results.add(link("Thử lại") { refresh() })
        }) {
            if (debounce) delay(300)
            val scope = state.scope
            val found = repo.recipes(scope, state.query, state.filters, page = page)
            val complete = previous + found
            results.removeAllViews()
            if (state.filters != Filters()) results.add(link("Xóa bộ lọc") { state.filters = Filters(); refresh() })
            if (complete.isEmpty()) empty(if (scope == "favorites") "Bạn chưa lưu món nào." else "Bạn chưa hoàn thành món nào.", results)
            else recipes(results, complete, "grid", scope) { refresh() }
            if (found.size == 24) results.add(link("Xem thêm") { refresh(page = page + 1, previous = complete) })
        }
    }
}
