package com.nshell.nsplayer.ui.main

import android.content.Intent
import android.os.Bundle
import android.os.Parcelable
import android.os.SystemClock
import android.util.Log
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.ImageButton
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import com.nshell.nsplayer.ui.base.BaseActivity
import com.nshell.nsplayer.ui.base.themeColor
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.doOnPreDraw
import androidx.lifecycle.ViewModelProvider
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import com.nshell.nsplayer.R
import com.nshell.nsplayer.ads.configureBannerAds
import com.nshell.nsplayer.data.cache.ActivityListStore
import com.nshell.nsplayer.data.repository.MediaStoreVideoRepository
import com.nshell.nsplayer.data.repository.VideoQuery
import com.nshell.nsplayer.data.repository.VideoQuerySource
import com.nshell.nsplayer.ui.player.PlayerActivity
import com.nshell.nsplayer.ui.settings.SettingsViewModel
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

class MainActivity : BaseActivity() {
    internal lateinit var statusText: TextView
    internal val delayedLoadingStatus by lazy { DelayedLoadingStatus(statusText) }
    internal lateinit var emptyText: TextView
    internal lateinit var folderTitle: TextView
    internal lateinit var folderHeader: View
    internal lateinit var headerBackButton: View
    internal lateinit var titleText: TextView
    internal lateinit var selectionBar: View
    internal lateinit var selectionPlayButton: ImageButton
    internal lateinit var selectionAllButton: ImageButton
    internal lateinit var selectionMoveButton: Button
    internal lateinit var selectionCopyButton: Button
    internal lateinit var selectionDeleteButton: Button
    internal lateinit var searchFieldContainer: View
    internal lateinit var searchInput: EditText
    internal lateinit var searchExitButton: View
    internal lateinit var searchButton: View
    internal lateinit var settingsButton: View
    internal lateinit var searchPreviewList: RecyclerView
    internal lateinit var searchPreviewAdapter: SearchPreviewAdapter
    internal lateinit var adapter: VideoListAdapter
    internal lateinit var viewModel: VideoBrowserViewModel
    internal lateinit var searchViewModel: VideoSearchViewModel
    internal lateinit var settingsViewModel: SettingsViewModel
    internal lateinit var selectionController: SelectionController
    internal lateinit var transferController: TransferController
    internal lateinit var list: RecyclerView
    internal lateinit var refreshLayout: SwipeRefreshLayout
    internal val browserState: VideoBrowserState
        get() = viewModel.currentState
    internal val browserBackGuard = BrowserBackGuard { SystemClock.uptimeMillis() }
    private var returningFromPlayer = false
    internal var initialSettingsApplied = false
    internal var pendingRestoredSelectionKeys: ArrayList<String>? = null
    internal var pendingListLayoutState: Parcelable? = null
    internal lateinit var mediaItemController: MediaItemController
    internal val isSearchMode: Boolean get() = searchViewModel.currentState.active
    internal val isShowingSearchResults: Boolean get() = searchViewModel.currentState.showingResults
    internal var suppressSearchTextChange = false
    internal val preferences by lazy { getSharedPreferences(PREFS, MODE_PRIVATE) }
    private val playlistExecutor: ExecutorService = Executors.newSingleThreadExecutor()

    private val copyDestinationLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        transferController.onCopyDestinationPicked(uri)
    }

    private val deletePermissionLauncher = registerForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        transferController.onDeletePermissionResult(result.resultCode)
    }

    private val renamePermissionLauncher = registerForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        mediaItemController.onRenamePermissionResult(result.resultCode)
    }

    private val folderRenameTreeLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        mediaItemController.onFolderPicked(uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        supportActionBar?.hide()

        statusText = findViewById(R.id.statusText)
        emptyText = findViewById(R.id.emptyText)
        folderTitle = findViewById(R.id.folderTitle)
        folderHeader = findViewById(R.id.folderHeader)
        headerBackButton = findViewById(R.id.headerBackButton)
        titleText = findViewById(R.id.titleText)
        selectionBar = findViewById(R.id.selectionBar)
        selectionPlayButton = findViewById(R.id.selectionPlayButton)
        selectionAllButton = findViewById(R.id.selectionAllButton)
        selectionMoveButton = findViewById(R.id.selectionMoveButton)
        selectionCopyButton = findViewById(R.id.selectionCopyButton)
        selectionDeleteButton = findViewById(R.id.selectionDeleteButton)
        searchFieldContainer = findViewById(R.id.searchFieldContainer)
        searchInput = findViewById(R.id.searchInput)
        searchExitButton = findViewById(R.id.searchExitButton)
        searchButton = findViewById(R.id.searchButton)
        settingsButton = findViewById(R.id.settingsButton)
        searchPreviewList = findViewById(R.id.searchPreviewList)

        list = findViewById(R.id.list)
        refreshLayout = findViewById(R.id.refreshLayout)
        refreshLayout.setColorSchemeColors(
            themeColor(com.google.android.material.R.attr.colorPrimary)
        )
        list.isVerticalScrollBarEnabled = true
        list.isScrollbarFadingEnabled = true
        list.scrollBarDefaultDelayBeforeFade = 600
        list.scrollBarFadeDuration = 350
        list.itemAnimator = null
        list.layoutManager = LinearLayoutManager(this)
        adapter = VideoListAdapter()
        selectionController = SelectionController(selectionBar, selectionAllButton, adapter)
        selectionController.bind()
        adapter.setOnItemClickListener { onItemSelected(it) }
        adapter.setOnItemOverflowClickListener { showItemBottomSheet(it) }
        adapter.setOnSelectionChangedListener { _, selectionMode ->
            selectionController.onSelectionChanged(selectionMode)
        }
        list.adapter = adapter
        refreshLayout.setOnRefreshListener {
            loadIfPermitted(useCache = false, showRefreshing = true)
        }

        viewModel = ViewModelProvider(
            this,
            VideoBrowserViewModelFactory(this, this, intent.extras)
        )[VideoBrowserViewModel::class.java]
        searchViewModel = ViewModelProvider(
            this, VideoSearchViewModelFactory(this, this)
        )[VideoSearchViewModel::class.java]
        returningFromPlayer = savedInstanceState?.getBoolean(STATE_RETURNING_FROM_PLAYER) ?: false
        restoreTransientUiState(savedInstanceState)
        settingsViewModel = ViewModelProvider(this)[SettingsViewModel::class.java]
        setupSearchUi()
        viewModel.getLoadState().observe(this) { renderLoadState(it) }
        var observedState = browserState
        viewModel.getState().observe(this) { state ->
            val previous = observedState
            observedState = state
            if (!previous.hasSameNavigation(state)) {
                pendingRestoredSelectionKeys = null
                pendingListLayoutState = null
                val generation = browserBackGuard.onNavigationChanged()
                // The old list was cleared by the ViewModel. Wait until the new header
                // and directory surface have reached the screen before allowing app exit.
                list.doOnPreDraw { browserBackGuard.onNavigationRendered(generation) }
            }
            val displayChanged = previous.videoDisplayMode != state.videoDisplayMode
            val tileSpanChanged = previous.tileSpanCount != state.tileSpanCount
            if (displayChanged || tileSpanChanged) {
                applyVideoDisplayMode()
            }
            val headerChanged =
                previous.currentMode != state.currentMode ||
                    previous.inFolderVideos != state.inFolderVideos ||
                    previous.hierarchyPath != state.hierarchyPath ||
                    previous.selectedBucketName != state.selectedBucketName
            if (headerChanged) {
                updateHeaderState()
            }
            if (initialSettingsApplied) syncSearchConfiguration()
        }
        settingsViewModel.getSettings().observe(this) { settings ->
            applySettings(settings)
        }

        mediaItemController = MediaItemController(
            activity = this,
            launchRenamePermission = { request -> renamePermissionLauncher.launch(request) },
            launchFolderPicker = { folderRenameTreeLauncher.launch(null) },
            onReloadRequested = {
                loadIfPermitted()
                searchViewModel.refresh()
            }
        )
        transferController = TransferController(
            activity = this,
            adapter = adapter,
            launchCopyDestination = { uri -> copyDestinationLauncher.launch(uri) },
            launchDeletePermission = { request -> deletePermissionLauncher.launch(request) },
            onReloadRequested = {
                pendingRestoredSelectionKeys = null
                loadIfPermitted()
                searchViewModel.refresh()
            }
        )

        selectionMoveButton.setOnClickListener { transferController.startMoveSelected() }
        selectionCopyButton.setOnClickListener { transferController.startCopySelected() }
        selectionDeleteButton.setOnClickListener { transferController.startDeleteSelected() }
        selectionPlayButton.setOnClickListener { playSelectedItems() }
        settingsButton.setOnClickListener { showSettingsDialog(it) }

        val backButton = findViewById<Button>(R.id.backButton)
        backButton.setOnClickListener {
            if (handleBackNavigation()) {
                return@setOnClickListener
            }
            setMode(VideoMode.FOLDERS)
        }

        headerBackButton.setOnClickListener {
            handleBackNavigation()
        }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (handleBackNavigation()) {
                    return
                }
                if (browserBackGuard.shouldConsumeRootBack()) {
                    return
                }
                isEnabled = false
                try {
                    onBackPressedDispatcher.onBackPressed()
                } finally {
                    // Root Back can background this Activity without destroying it.
                    isEnabled = true
                }
            }
        })

        val topBar = findViewById<View>(R.id.topBar)
        ViewCompat.setOnApplyWindowInsetsListener(topBar) { view, insets ->
            val topInset = insets.getInsets(WindowInsetsCompat.Type.systemBars()).top
            view.setPadding(
                view.paddingLeft,
                topInset + dpToPx(12),
                view.paddingRight,
                view.paddingBottom
            )
            insets
        }

        updateHeaderState()
        configureBannerAds()
    }

    override fun onResume() {
        super.onResume()
        if (returningFromPlayer) {
            returningFromPlayer = false
            browserBackGuard.onNavigationHandled()
        }
        settingsViewModel.refresh()
        if (initialSettingsApplied) syncSearchConfiguration()
    }

    internal fun launchPlayer(intent: Intent) {
        returningFromPlayer = true
        startActivity(intent)
    }

    override fun onDestroy() {
        delayedLoadingStatus.cancel()
        super.onDestroy()
        playlistExecutor.shutdown()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(STATE_RETURNING_FROM_PLAYER, returningFromPlayer)
        val selectedKeys = pendingRestoredSelectionKeys ?: adapter.getSelectedKeys()
        if (selectedKeys.isNotEmpty()) {
            val estimatedBytes = selectedKeys.sumOf { it.length.toLong() * 2 + 8 }
            if (estimatedBytes <= MAX_INLINE_SELECTION_BYTES) {
                outState.putStringArrayList(STATE_SELECTION_KEYS, selectedKeys)
            } else {
                ActivityListStore.saveSelection(this, selectedKeys)?.let { id ->
                    outState.putString(STATE_SELECTION_ID, id)
                }
            }
        }
        list.layoutManager?.onSaveInstanceState()?.let { state ->
            outState.putParcelable(STATE_LIST_LAYOUT, state)
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != REQUEST_PERMISSION) {
            return
        }
        syncSearchConfiguration()
        if (hasVideoPermission()) {
            loadIfPermitted()
        } else {
            delayedLoadingStatus.cancel()
            statusText.text = getString(R.string.permission_denied)
            statusText.visibility = View.VISIBLE
        }
    }

    private fun playSelectedItems() {
        val selected = adapter.getSelectedItems()
        if (selected.isEmpty()) {
            Toast.makeText(this, getString(R.string.playlist_empty), Toast.LENGTH_SHORT).show()
            return
        }
        Toast.makeText(this, getString(R.string.playlist_loading), Toast.LENGTH_SHORT).show()
        val current = browserState
        val queryOptions = current.toQueryOptions()
        val resolver = contentResolver
        val repository = MediaStoreVideoRepository()
        val mapper = VideoDisplayItemMapper(this)
        playlistExecutor.execute {
            val collected = try {
                val items = mutableListOf<DisplayItem>()
                for (item in selected) {
                    when (item.type) {
                        DisplayItem.Type.VIDEO -> {
                            if (!item.contentUri.isNullOrEmpty()) {
                                items.add(item)
                            }
                        }
                        DisplayItem.Type.FOLDER -> {
                            val bucket = item.bucketId ?: continue
                            items.addAll(
                                mapper.map(repository.load(
                                    VideoQuery(VideoQuerySource.Folder(bucket), queryOptions),
                                    resolver
                                ))
                            )
                        }
                        DisplayItem.Type.HIERARCHY -> {
                            val path = item.bucketId ?: continue
                            items.addAll(
                                mapper.map(repository.load(
                                    VideoQuery(VideoQuerySource.HierarchyVideos(path), queryOptions),
                                    resolver
                                ))
                            )
                        }
                    }
                }
                items
            } catch (error: RuntimeException) {
                Log.w("MainActivity", "Failed to load playlist", error)
                runOnUiThread {
                    if (!isFinishing && !isDestroyed) {
                        Toast.makeText(this, R.string.playlist_load_failed, Toast.LENGTH_SHORT).show()
                    }
                }
                return@execute
            }
            val unique = LinkedHashMap<String, DisplayItem>()
            for (item in collected) {
                val uri = item.contentUri ?: continue
                if (!unique.containsKey(uri)) {
                    unique[uri] = item
                }
            }
            val playlist = unique.map { (uri, item) -> uri to item.title }
            val playlistId = if (playlist.isNotEmpty()) {
                ActivityListStore.savePlaylist(applicationContext, playlist)
            } else {
                null
            }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (playlist.isEmpty()) {
                    Toast.makeText(this, getString(R.string.playlist_empty), Toast.LENGTH_SHORT).show()
                    return@runOnUiThread
                }
                if (playlistId == null) {
                    Toast.makeText(this, R.string.playlist_load_failed, Toast.LENGTH_SHORT).show()
                    return@runOnUiThread
                }
                val intent = PlayerActivity.createLaunchIntent(this)
                    .putExtra(PlayerActivity.EXTRA_PLAYLIST_ID, playlistId)
                    .putExtra(PlayerActivity.EXTRA_PLAYLIST_INDEX, 0)
                launchPlayer(intent)
                selectionController.clearSelection()
            }
        }
    }

    companion object {
        internal const val REQUEST_PERMISSION = 1001
        internal const val PREFS = "nsplayer_prefs"
        internal const val VOLUME_PREFIX = "volume:"
        private const val STATE_RETURNING_FROM_PLAYER = "state_returning_from_player"
        private const val STATE_SELECTION_KEYS = "state_selection_keys"
        private const val STATE_SELECTION_ID = "state_selection_id"
        private const val MAX_INLINE_SELECTION_BYTES = 32 * 1024L
        private const val STATE_LIST_LAYOUT = "state_list_layout"
    }

    private fun restoreTransientUiState(savedInstanceState: Bundle?) {
        if (savedInstanceState == null) {
            return
        }
        pendingRestoredSelectionKeys = savedInstanceState.getString(STATE_SELECTION_ID)?.let { id ->
            ActivityListStore.loadSelection(this, id)
        } ?: savedInstanceState.getStringArrayList(STATE_SELECTION_KEYS)
        @Suppress("DEPRECATION")
        val layoutState = savedInstanceState.getParcelable<Parcelable>(STATE_LIST_LAYOUT)
        pendingListLayoutState = layoutState
    }
}
