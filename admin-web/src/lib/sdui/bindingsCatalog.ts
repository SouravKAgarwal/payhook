import type { SduiBindingContext } from "./conditionEvaluator";
import type { AppRole } from "./schema";

export interface BindingCatalogEntry {
  key: string;
  kind: "string" | "flag" | "number";
  category: string;
  description: string;
  sampleValue: string;
}

export const BINDING_CATALOG: BindingCatalogEntry[] = [
  { key: "home.greeting", kind: "string", category: "Home", description: "Time-aware greeting & device name", sampleValue: "Good evening • Main Counter" },
  { key: "home.todayTotalFormatted", kind: "string", category: "Home", description: "Today's total captured amount with ₹", sampleValue: "₹14,850.00" },
  { key: "home.todayCountLabel", kind: "string", category: "Home", description: "Pluralized today transaction count", sampleValue: "27 payments" },
  { key: "home.lastPaymentLabel", kind: "string", category: "Home", description: "Relative timestamp of latest payment", sampleValue: "Last payment 2m ago" },
  { key: "home.showSetupBanner", kind: "flag", category: "Home", description: "True when notification access is missing", sampleValue: "true" },
  { key: "network.isOnline", kind: "flag", category: "Network & Sync", description: "True when internet connectivity is active", sampleValue: "true" },
  { key: "update.showBanner", kind: "flag", category: "Updates", description: "True when an APK update is available", sampleValue: "false" },
  { key: "update.title", kind: "string", category: "Updates", description: "Update banner headline", sampleValue: "Update available (v1.2.0)" },
  { key: "update.subtitle", kind: "string", category: "Updates", description: "Update release notes or download state", sampleValue: "Faster UPI receipt capture & Compose UI" },
  { key: "update.actionLabel", kind: "string", category: "Updates", description: "Update CTA label", sampleValue: "Install" },
  { key: "update.progress", kind: "number", category: "Updates", description: "APK download progress 0..1", sampleValue: "0.65" },
  { key: "capabilities.canListen", kind: "flag", category: "Capabilities", description: "True for ADMIN/STANDALONE, false for VIEWER", sampleValue: "true" },
  { key: "settings.listenerEnabled", kind: "flag", category: "Settings", description: "Master payment alert capture toggle", sampleValue: "true" },
  { key: "settings.bankSmsEnabled", kind: "flag", category: "Settings", description: "SMS fallback parser enabled", sampleValue: "true" },
  { key: "settings.smsAntiSpoof", kind: "flag", category: "Settings", description: "Require trusted sender headers for SMS", sampleValue: "true" },
  { key: "settings.paymentAlerts", kind: "flag", category: "Settings", description: "Show notification pop-up on payment", sampleValue: "true" },
  { key: "settings.soundboxEnabled", kind: "flag", category: "Settings", description: "Speak payment amount aloud via TTS", sampleValue: "false" },
  { key: "settings.biometricLock", kind: "flag", category: "Settings", description: "Require biometric/PIN unlock on resume", sampleValue: "true" },
  { key: "settings.devicesSummary", kind: "string", category: "Settings", description: "Devices row subtitle in Settings", sampleValue: "2 counters connected" },
  { key: "settings.themeMode", kind: "string", category: "Settings", description: "SYSTEM | LIGHT | DARK", sampleValue: "SYSTEM" },
  { key: "app.versionName", kind: "string", category: "System", description: "Installed Android app version name", sampleValue: "1.1.000" },
  { key: "tx.canDelete", kind: "flag", category: "Transaction Sheet", description: "Whether delete button is allowed", sampleValue: "true" },
  { key: "tx.amountFormatted", kind: "string", category: "Transaction Sheet", description: "Formatted amount e.g. +₹499.00", sampleValue: "+₹499.00" },
  { key: "tx.statusLabel", kind: "string", category: "Transaction Sheet", description: "Needs review label when unmatched", sampleValue: "" },
  { key: "tx.dateTimeFormatted", kind: "string", category: "Transaction Sheet", description: "Formatted transaction date & time", sampleValue: "23 Dec, 6:42 PM" },
  { key: "tx.senderName", kind: "string", category: "Transaction Sheet", description: "Payer name", sampleValue: "Rohan Sharma" },
  { key: "tx.sourceApp", kind: "string", category: "Transaction Sheet", description: "Source app / Bank SMS", sampleValue: "Paytm" },
  { key: "tx.deviceName", kind: "string", category: "Transaction Sheet", description: "Capturing counter phone name", sampleValue: "Main Counter" },
  { key: "tx.utrDisplay", kind: "string", category: "Transaction Sheet", description: "UTR reference or dash", sampleValue: "535712849201" },
  { key: "tx.utrRaw", kind: "string", category: "Transaction Sheet", description: "Blank when UTR missing (for Copy visibility)", sampleValue: "535712849201" },
];

export type SimulatorPresetId = "admin_healthy" | "standalone_setup" | "team_viewer" | "update_downloading";

export interface SimulatorState extends SduiBindingContext {
  role: AppRole;
  presetId: SimulatorPresetId;
  hasQrProfile: boolean;
  isLoadingFeed: boolean;
  isActivitySearchOpen: boolean;
  hasTransactions: boolean;
}

export function createSimulatorState(presetId: SimulatorPresetId): SimulatorState {
  const baseStrings: Record<string, string> = {
    "home.greeting": "Good evening • Main Counter",
    "home.todayTotalFormatted": "₹18,450.00",
    "home.todayCountLabel": "32 payments",
    "home.lastPaymentLabel": "Last payment 3m ago",
    "update.title": "Update available (v1.2.0)",
    "update.subtitle": "Improved Compose SDUI performance & offline QR",
    "update.actionLabel": "Download",
    "settings.devicesSummary": "3 store devices active",
    "settings.themeMode": "SYSTEM",
    "app.versionName": "1.1.000",
    "tx.amountFormatted": "+₹499.00",
    "tx.statusLabel": "",
    "tx.dateTimeFormatted": "23 Dec, 6:42 PM",
    "tx.senderName": "Ananya Verma",
    "tx.sourceApp": "Paytm for Business",
    "tx.deviceName": "Billing Desk 1",
    "tx.utrDisplay": "535719002418",
    "tx.utrRaw": "535719002418",
    "qr.upiId": "sharmastores@paytm",
    "qr.payeeName": "Sharma General Store",
  };

  switch (presetId) {
    case "standalone_setup":
      return {
        presetId,
        role: "STANDALONE",
        hasQrProfile: false,
        isLoadingFeed: false,
        isActivitySearchOpen: false,
        hasTransactions: false,
        flags: {
          "home.showSetupBanner": true,
          "update.showBanner": false,
          "capabilities.canListen": true,
          "settings.listenerEnabled": true,
          "settings.bankSmsEnabled": false,
          "settings.smsAntiSpoof": true,
          "settings.paymentAlerts": true,
          "settings.soundboxEnabled": false,
          "settings.biometricLock": false,
          "network.isOnline": true,
          "tx.canDelete": true,
        },
        strings: {
          ...baseStrings,
          "home.greeting": "Good morning • This Phone",
          "home.todayTotalFormatted": "₹0.00",
          "home.todayCountLabel": "0 payments",
          "home.lastPaymentLabel": "Waiting for first payment",
          "settings.devicesSummary": "Standalone mode",
        },
        numbers: {},
      };
    case "team_viewer":
      return {
        presetId,
        role: "VIEWER",
        hasQrProfile: true,
        isLoadingFeed: false,
        isActivitySearchOpen: false,
        hasTransactions: true,
        flags: {
          "home.showSetupBanner": false,
          "update.showBanner": false,
          "capabilities.canListen": false,
          "settings.listenerEnabled": false,
          "settings.bankSmsEnabled": false,
          "settings.smsAntiSpoof": true,
          "settings.paymentAlerts": true,
          "settings.soundboxEnabled": true,
          "settings.biometricLock": true,
          "network.isOnline": true,
          "tx.canDelete": false,
        },
        strings: {
          ...baseStrings,
          "home.greeting": "Good evening • Counter 2",
          "settings.devicesSummary": "Paired with Main Counter",
        },
        numbers: {},
      };
    case "update_downloading":
      return {
        presetId,
        role: "ADMIN",
        hasQrProfile: true,
        isLoadingFeed: false,
        isActivitySearchOpen: false,
        hasTransactions: true,
        flags: {
          "home.showSetupBanner": false,
          "update.showBanner": true,
          "capabilities.canListen": true,
          "settings.listenerEnabled": true,
          "settings.bankSmsEnabled": true,
          "settings.smsAntiSpoof": true,
          "settings.paymentAlerts": true,
          "settings.soundboxEnabled": true,
          "settings.biometricLock": true,
          "network.isOnline": true,
          "tx.canDelete": true,
        },
        strings: {
          ...baseStrings,
          "update.title": "Downloading update...",
          "update.subtitle": "64% completed",
          "update.actionLabel": "Cancel",
        },
        numbers: { "update.progress": 0.64 },
      };
    case "admin_healthy":
    default:
      return {
        presetId: "admin_healthy",
        role: "ADMIN",
        hasQrProfile: true,
        isLoadingFeed: false,
        isActivitySearchOpen: false,
        hasTransactions: true,
        flags: {
          "home.showSetupBanner": false,
          "update.showBanner": true,
          "capabilities.canListen": true,
          "settings.listenerEnabled": true,
          "settings.bankSmsEnabled": true,
          "settings.smsAntiSpoof": true,
          "settings.paymentAlerts": true,
          "settings.soundboxEnabled": true,
          "settings.biometricLock": true,
          "network.isOnline": true,
          "tx.canDelete": true,
        },
        strings: baseStrings,
        numbers: {},
      };
  }
}

export const ACTION_TYPES = [
  { type: "navigate_tab", label: "Navigate Tab" },
  { type: "open_sheet", label: "Open Bottom Sheet" },
  { type: "open_dialog", label: "Open Dialog" },
  { type: "dismiss_overlay", label: "Dismiss Modal/Overlay" },
  { type: "dismiss_banner", label: "Dismiss Banner" },
  { type: "copy_text", label: "Copy Binding Text" },
  { type: "open_system_settings", label: "Open OS Settings" },
  { type: "request_sms_permission", label: "Request SMS Permission" },
  { type: "toggle_pref", label: "Toggle Setting Pref" },
  { type: "set_theme_mode", label: "Set Theme Mode" },
  { type: "scan_qr", label: "Scan QR Camera" },
  { type: "upload_qr", label: "Upload QR Image" },
  { type: "share_qr", label: "Share QR Card" },
  { type: "export_transactions", label: "Export Transactions" },
  { type: "clear_local_logs", label: "Clear Local Logs" },
  { type: "open_onboarding", label: "Open Role Onboarding" },
  { type: "open_url", label: "Open Safe HTTPS URL" },
  { type: "sign_out_owner", label: "Sign Out Store Owner" },
  { type: "disconnect_store", label: "Disconnect Team Phone" },
  { type: "clear_shared_feed", label: "Clear Shared Feed" },
  { type: "sync_all_local", label: "Sync All Local" },
  { type: "start_app_update", label: "Start App Update" },
  { type: "unlock_biometric", label: "Trigger Biometric Prompt" },
  { type: "unlock_pin", label: "Trigger Device PIN Prompt" },
  { type: "show_toast", label: "Show Toast Message" },
  { type: "submit_form", label: "Submit Form" },
  { type: "custom", label: "Custom Hook Action" },
] as const;
