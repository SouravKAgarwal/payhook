package com.codily.payhook.features.onboarding

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.codily.payhook.R
import com.codily.payhook.core.designsystem.theme.PayHookTheme
import com.codily.payhook.core.designsystem.theme.SduiIcon
import com.codily.payhook.domain.model.SystemPermissionsSnapshot
import com.codily.payhook.domain.sdui.SduiBindingContext
import com.codily.payhook.domain.sdui.SduiBundle
import com.codily.payhook.domain.sdui.SduiIconRef
import com.codily.payhook.domain.sdui.SduiScreenId
import com.codily.payhook.features.sdui.RenderSduiNode
import com.codily.payhook.features.sdui.SduiRenderEnvironment
import com.codily.payhook.features.sdui.widgets.OnboardingUiState
import com.codily.payhook.features.sdui.widgets.RenderDomainCompositeNode
import com.codily.payhook.features.sdui.widgets.SduiDomainBindings

enum class OnboardingStep {
    ROLE_CHOICE,
    ADMIN_AUTH,
    TEAM_PAIR,
    PERMISSIONS,
}

@Composable
fun OnboardingScreen(
    bundle: SduiBundle,
    currentStep: OnboardingStep,
    totalSteps: Int,
    launchedFromSettings: Boolean,
    permissions: SystemPermissionsSnapshot,
    state: OnboardingUiState,
    onUpdateState: (OnboardingUiState) -> Unit,
    onStepChange: (OnboardingStep) -> Unit,
    onBack: () -> Unit,
    onSubmitAdmin: () -> Unit,
    onSubmitTeam: () -> Unit,
    onScanTeamQr: () -> Unit,
    onPermissionAction: (String) -> Unit,
    onFinish: () -> Unit,
) {
    val colors = PayHookTheme.colors
    val dims = PayHookTheme.dimensions
    var showMissingNotifDialog by remember { mutableStateOf(false) }

    BackHandler(enabled = (currentStep != OnboardingStep.ROLE_CHOICE) || launchedFromSettings) {
        onBack()
    }

    val showBack = (currentStep != OnboardingStep.ROLE_CHOICE) || launchedFromSettings
    val stepIndex = when (currentStep) {
        OnboardingStep.ROLE_CHOICE -> 1
        OnboardingStep.ADMIN_AUTH -> 2
        OnboardingStep.TEAM_PAIR -> totalSteps - 1
        OnboardingStep.PERMISSIONS -> totalSteps
    }
    val displayedTotal = if (currentStep == OnboardingStep.ROLE_CHOICE) 3 else totalSteps
    val topBar = bundle.navigation.topBar

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.surface)
            .safeDrawingPadding()
            .imePadding(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 520.dp)
                .fillMaxWidth()
                .padding(horizontal = dims.screenHorizontalPaddingDp.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (showBack) {
                    IconButton(
                        onClick = onBack,
                        enabled = !state.isAdminSubmitting && !state.isTeamSubmitting,
                        modifier = Modifier
                            .size(48.dp)
                            .clip(CircleShape)
                            .background(colors.surfaceVariant)
                            .border(0.75.dp, colors.outlineVariant, CircleShape),
                    ) {
                        SduiIcon(
                            iconRef = SduiIconRef(iconId = "ic_arrow_back", sizeDp = 18f),
                            bundleIcons = bundle.icons,
                            contentDescription = stringResource(R.string.cd_back),
                            fallbackTint = colors.onSurface,
                        )
                    }
                } else {
                    SduiIcon(
                        iconRef = topBar.logoIcon,
                        bundleIcons = bundle.icons,
                        contentDescription = stringResource(R.string.cd_app_logo),
                    )
                }
                Spacer(modifier = Modifier.width(10.dp))
                Text(
                    text = bundle.strings["app_name"] ?: stringResource(R.string.app_name),
                    style = PayHookTheme.typography.headerBrand,
                    color = colors.onSurface,
                    modifier = Modifier.weight(1f),
                )
                if (currentStep != OnboardingStep.ROLE_CHOICE) Text(
                    text = stringResource(R.string.onboarding_step_fmt, stepIndex, displayedTotal),
                    style = PayHookTheme.typography.labelMd,
                    color = colors.onSurfaceVariant,
                )
            }

            if (currentStep != OnboardingStep.ROLE_CHOICE) Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                repeat(displayedTotal.coerceAtLeast(1)) { idx ->
                    val active = (idx + 1) <= stepIndex
                    val barColor by animateColorAsState(
                        targetValue = if (active) colors.primary else colors.outlineVariant,
                        animationSpec = tween(durationMillis = 220),
                        label = "onboarding_step_bar_$idx",
                    )
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(4.dp)
                            .clip(CircleShape)
                            .background(barColor),
                    )
                }
            }
        }

        AnimatedContent(
            targetState = currentStep,
            transitionSpec = {
                val direction = if (targetState.ordinal >= initialState.ordinal) 1 else -1
                val enter = slideInHorizontally(tween(240, easing = FastOutSlowInEasing)) { width ->
                    (width * 0.14f * direction).toInt()
                } + fadeIn(tween(220))
                val exit = slideOutHorizontally(tween(200, easing = FastOutSlowInEasing)) { width ->
                    (-width * 0.10f * direction).toInt()
                } + fadeOut(tween(180))
                enter togetherWith exit
            },
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            label = "onboarding_step_transition",
        ) { targetStep ->
            val targetScreenId = when (targetStep) {
                OnboardingStep.ROLE_CHOICE -> SduiScreenId.ONBOARDING_ROLE
                OnboardingStep.ADMIN_AUTH -> SduiScreenId.ONBOARDING_ADMIN_AUTH
                OnboardingStep.TEAM_PAIR -> SduiScreenId.ONBOARDING_TEAM_PAIR
                OnboardingStep.PERMISSIONS -> SduiScreenId.ONBOARDING_PERMISSIONS
            }
            val screen = bundle.screens[targetScreenId]

            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = if (targetStep == OnboardingStep.ROLE_CHOICE) BiasAlignment(0f, -0.45f) else Alignment.TopCenter,
            ) {
                Column(
                    modifier = Modifier
                        .widthIn(max = 520.dp)
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState()),
                ) {
                    if (screen != null) {
                        val bindings = SduiDomainBindings(
                            permissions = permissions,
                            onboardingState = state,
                            onPermissionAction = onPermissionAction,
                            onOnboardingSelectAdmin = { onStepChange(OnboardingStep.ADMIN_AUTH) },
                            onOnboardingSelectTeam = { onStepChange(OnboardingStep.TEAM_PAIR) },
                            onOnboardingUpdate = onUpdateState,
                            onOnboardingAdminSubmit = onSubmitAdmin,
                            onOnboardingTeamSubmit = onSubmitTeam,
                            onOnboardingScanTeamQr = onScanTeamQr,
                            onOnboardingFinish = {
                                if (permissions.notifGranted) {
                                    onFinish()
                                } else {
                                    showMissingNotifDialog = true
                                }
                            },
                            onOnboardingFinishLater = onFinish,
                        )
                        val env = SduiRenderEnvironment(
                            bundle = bundle,
                            bindingContext = SduiBindingContext(),
                            onCompositeRender = { node, renderEnv, mod ->
                                RenderDomainCompositeNode(node, renderEnv, bindings, mod)
                            },
                        )
                        RenderSduiNode(node = screen.root, env = env)
                    }
                }
            }
        }
    }

    if (showMissingNotifDialog) {
        AlertDialog(
            onDismissRequest = { showMissingNotifDialog = false },
            containerColor = colors.surfaceContainerLowest,
            title = { Text(stringResource(R.string.perm_notif_title), style = PayHookTheme.typography.titleLg) },
            text = { Text(stringResource(R.string.onboarding_perms_required_note), style = PayHookTheme.typography.bodyMd) },
            dismissButton = {
                TextButton(
                    onClick = {
                        showMissingNotifDialog = false
                        onFinish()
                    },
                ) {
                    Text(stringResource(R.string.onboarding_skip_for_now))
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        showMissingNotifDialog = false
                        onPermissionAction("notification_listener")
                    },
                ) {
                    Text(stringResource(R.string.btn_grant))
                }
            },
        )
    }
}
