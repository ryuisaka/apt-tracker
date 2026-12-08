package com.naverland.tracker

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.CompareArrows
import androidx.compose.material.icons.filled.Apartment
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.core.content.ContextCompat
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.naverland.tracker.ui.screens.ComplexCompareScreen
import com.naverland.tracker.ui.screens.ComplexDetailScreen
import com.naverland.tracker.ui.screens.HomeScreen
import com.naverland.tracker.ui.screens.SyncSettingsScreen
import com.naverland.tracker.ui.theme.NaverLandTrackerTheme
import com.naverland.tracker.ui.viewmodel.ComplexCompareViewModel
import com.naverland.tracker.ui.viewmodel.ComplexDetailViewModel
import com.naverland.tracker.ui.viewmodel.MainViewModel

class MainActivity : ComponentActivity() {

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { _ -> }

    /** 변동 알림을 눌러 들어온 경우 열어야 할 단지번호. 화면 이동 후 null 로 되돌립니다. */
    private var pendingOpenComplexNo by mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        // 상태바·내비게이션바 아이콘 색을 라이트/다크 테마에 맞추고 화면을 가장자리까지 사용
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)

        requestNotificationPermissionIfNeeded()
        if (savedInstanceState == null) {
            pendingOpenComplexNo = intent?.getStringExtra(EXTRA_OPEN_COMPLEX_NO)
        }

        setContent {
            NaverLandTrackerTheme {
                NaverLandTrackerNavHost(
                    openComplexNo = pendingOpenComplexNo,
                    onOpenComplexHandled = { pendingOpenComplexNo = null }
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        intent.getStringExtra(EXTRA_OPEN_COMPLEX_NO)?.let { pendingOpenComplexNo = it }
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    companion object {
        const val EXTRA_OPEN_COMPLEX_NO = "extra_open_complex_no"
    }
}

@Composable
fun NaverLandTrackerNavHost(
    openComplexNo: String? = null,
    onOpenComplexHandled: () -> Unit = {}
) {
    val navController = rememberNavController()
    val mainViewModel: MainViewModel = viewModel()
    val detailViewModel: ComplexDetailViewModel = viewModel()
    val compareViewModel: ComplexCompareViewModel = viewModel()

    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = navBackStackEntry?.destination?.route
    val showBottomBar = currentRoute == "home" || currentRoute == "compare"

    LaunchedEffect(openComplexNo) {
        if (!openComplexNo.isNullOrBlank()) {
            navController.navigate("detail/$openComplexNo") {
                popUpTo("home")
                launchSingleTop = true
            }
            onOpenComplexHandled()
        }
    }

    Scaffold(
        bottomBar = {
            if (showBottomBar) {
                NavigationBar(
                    containerColor = MaterialTheme.colorScheme.surface
                ) {
                    NavigationBarItem(
                        selected = currentRoute == "home",
                        onClick = {
                            navController.navigate("home") {
                                popUpTo(navController.graph.findStartDestination().id) {
                                    saveState = true
                                }
                                launchSingleTop = true
                                restoreState = true
                            }
                        },
                        icon = { Icon(Icons.Default.Apartment, contentDescription = null) },
                        label = {
                            Text(
                                text = "매물 트래커",
                                fontWeight = if (currentRoute == "home") FontWeight.Bold else FontWeight.Normal
                            )
                        }
                    )
                    NavigationBarItem(
                        selected = currentRoute == "compare",
                        onClick = {
                            navController.navigate("compare") {
                                popUpTo(navController.graph.findStartDestination().id) {
                                    saveState = true
                                }
                                launchSingleTop = true
                                restoreState = true
                            }
                        },
                        icon = { Icon(Icons.AutoMirrored.Filled.CompareArrows, contentDescription = null) },
                        label = {
                            Text(
                                text = "단지 비교",
                                fontWeight = if (currentRoute == "compare") FontWeight.Bold else FontWeight.Normal
                            )
                        }
                    )
                }
            }
        }
    ) { outerPadding ->
        val bottomPad = PaddingValues(bottom = outerPadding.calculateBottomPadding())
        NavHost(
            navController = navController,
            startDestination = "home",
            modifier = if (showBottomBar) {
                Modifier
                    .padding(bottomPad)
                    .consumeWindowInsets(bottomPad)
            } else {
                Modifier
            }
        ) {
            composable("home") {
                HomeScreen(
                    viewModel = mainViewModel,
                    onOpenComplexDetail = { complexNo ->
                        navController.navigate("detail/$complexNo")
                    },
                    onOpenSyncSettings = {
                        navController.navigate("sync_settings")
                    }
                )
            }

            composable("compare") {
                ComplexCompareScreen(
                    viewModel = compareViewModel,
                    onOpenComplexDetail = { complexNo ->
                        navController.navigate("detail/$complexNo")
                    }
                )
            }

            composable(
                route = "detail/{complexNo}",
                arguments = listOf(
                    navArgument("complexNo") { type = NavType.StringType }
                )
            ) { backStackEntry ->
                val complexNo = backStackEntry.arguments?.getString("complexNo").orEmpty()
                ComplexDetailScreen(
                    complexNo = complexNo,
                    viewModel = detailViewModel,
                    onNavigateBack = { navController.popBackStack() },
                    onCompareComplex = { targetNo, selectedAreaNos ->
                        compareViewModel.startComparisonFromDetail(targetNo, selectedAreaNos)
                        navController.navigate("compare") {
                            popUpTo(navController.graph.findStartDestination().id) {
                                saveState = true
                            }
                            launchSingleTop = true
                        }
                    }
                )
            }

            composable("sync_settings") {
                SyncSettingsScreen(
                    viewModel = mainViewModel,
                    onNavigateBack = { navController.popBackStack() }
                )
            }
        }
    }
}
