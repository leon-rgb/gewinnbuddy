import { fireEvent, render, screen } from '@testing-library/react';
import { describe, expect, it, vi } from 'vitest';
import * as nativeShare from '../lib/nativeShare';
import { FloatingAssistCard } from './FloatingAssistCard';

describe('FloatingAssistCard', () => {
  it('renders Android overlay onboarding, accessibility setup, and start flow when running in native Android', () => {
    vi.spyOn(nativeShare, 'isNativeAndroid').mockReturnValue(true);
    const onRequestPermission = vi.fn().mockResolvedValue(undefined);
    const onRequestAccessibility = vi.fn().mockResolvedValue(undefined);
    const onOpenAppDetails = vi.fn().mockResolvedValue(undefined);
    const onToggleAutoSubmit = vi.fn();
    const onStartOverlay = vi.fn().mockResolvedValue(undefined);

    const { rerender } = render(
      <FloatingAssistCard
        overlayStatus={{
          supported: true,
          canDrawOverlays: false,
          isRunning: false,
          accessibilityEnabled: false,
        }}
        hasApiKey={true}
        isBusy={false}
        autoSubmitActions={true}
        onToggleAutoSubmitActions={onToggleAutoSubmit}
        onRequestOverlayPermission={onRequestPermission}
        onRequestAccessibilityPermission={onRequestAccessibility}
        onOpenAppDetailsSettings={onOpenAppDetails}
        onStartOverlay={onStartOverlay}
        onStopOverlay={vi.fn().mockResolvedValue(undefined)}
        onOpenInstagram={vi.fn().mockResolvedValue(undefined)}
        onBrowserScreenScan={vi.fn().mockResolvedValue(undefined)}
        onNavigateTab={vi.fn()}
      />,
    );

    const permBtn = screen.getByRole('button', { name: /Über anderen Apps einblenden/i });
    fireEvent.click(permBtn);
    expect(onRequestPermission).toHaveBeenCalledTimes(1);
    expect(screen.getByRole('button', { name: /Schwebenden Knopf starten/i })).toBeDisabled();

    fireEvent.click(
      screen.getByRole('button', { name: /Bedienungshilfe aktivieren/i }),
    );
    expect(onRequestAccessibility).toHaveBeenCalledTimes(1);

    fireEvent.click(screen.getByRole('button', { name: /App-Info öffnen/i }));
    expect(onOpenAppDetails).toHaveBeenCalledTimes(1);

    rerender(
      <FloatingAssistCard
        overlayStatus={{
          supported: true,
          canDrawOverlays: true,
          isRunning: false,
          accessibilityEnabled: false,
        }}
        hasApiKey={true}
        isBusy={false}
        autoSubmitActions={true}
        onToggleAutoSubmitActions={onToggleAutoSubmit}
        onRequestOverlayPermission={onRequestPermission}
        onRequestAccessibilityPermission={onRequestAccessibility}
        onOpenAppDetailsSettings={onOpenAppDetails}
        onStartOverlay={onStartOverlay}
        onStopOverlay={vi.fn().mockResolvedValue(undefined)}
        onOpenInstagram={vi.fn().mockResolvedValue(undefined)}
        onBrowserScreenScan={vi.fn().mockResolvedValue(undefined)}
        onNavigateTab={vi.fn()}
      />,
    );

    const startBtn = screen.getByRole('button', { name: /Schwebenden Knopf starten/i });
    expect(startBtn).not.toBeDisabled();
    fireEvent.click(startBtn);
    expect(onStartOverlay).toHaveBeenCalledTimes(1);
  });

  it('shows active controls and auto-submit toggle when overlay and accessibility are active', () => {
    vi.spyOn(nativeShare, 'isNativeAndroid').mockReturnValue(true);
    const onOpenInstagram = vi.fn().mockResolvedValue(undefined);
    const onStopOverlay = vi.fn().mockResolvedValue(undefined);
    const onToggleAutoSubmit = vi.fn();

    render(
      <FloatingAssistCard
        overlayStatus={{
          supported: true,
          canDrawOverlays: true,
          isRunning: true,
          accessibilityEnabled: true,
        }}
        hasApiKey={true}
        isBusy={false}
        autoSubmitActions={true}
        onToggleAutoSubmitActions={onToggleAutoSubmit}
        onRequestOverlayPermission={vi.fn().mockResolvedValue(undefined)}
        onRequestAccessibilityPermission={vi.fn().mockResolvedValue(undefined)}
        onOpenAppDetailsSettings={vi.fn().mockResolvedValue(undefined)}
        onStartOverlay={vi.fn().mockResolvedValue(undefined)}
        onStopOverlay={onStopOverlay}
        onOpenInstagram={onOpenInstagram}
        onBrowserScreenScan={vi.fn().mockResolvedValue(undefined)}
        onNavigateTab={vi.fn()}
      />,
    );

    expect(screen.getAllByText('Aktiv').length).toBeGreaterThanOrEqual(2);
    expect(
      screen.queryByRole('button', { name: /Bedienungshilfe aktivieren/i }),
    ).not.toBeInTheDocument();

    fireEvent.click(screen.getByRole('button', { name: /Zu Instagram wechseln/i }));
    expect(onOpenInstagram).toHaveBeenCalledTimes(1);

    fireEvent.click(screen.getByRole('button', { name: /Schwebenden Knopf beenden/i }));
    expect(onStopOverlay).toHaveBeenCalledTimes(1);

    const autoSubmitToggle = screen.getByRole('checkbox', {
      name: /Kommentar, DM & Story direkt absenden/i,
    });
    expect(autoSubmitToggle).toBeChecked();
    fireEvent.click(autoSubmitToggle);
    expect(onToggleAutoSubmit).toHaveBeenCalledWith(false);
  });

  it('shows APK download and optional browser screen scan outside native Android', () => {
    vi.spyOn(nativeShare, 'isNativeAndroid').mockReturnValue(false);
    vi.spyOn(nativeShare, 'canBrowserDisplayCapture').mockReturnValue(true);
    const onScan = vi.fn().mockResolvedValue(undefined);

    render(
      <FloatingAssistCard
        overlayStatus={{
          supported: false,
          canDrawOverlays: false,
          isRunning: false,
          accessibilityEnabled: false,
        }}
        hasApiKey={true}
        isBusy={false}
        autoSubmitActions={true}
        onToggleAutoSubmitActions={vi.fn()}
        onRequestOverlayPermission={vi.fn().mockResolvedValue(undefined)}
        onRequestAccessibilityPermission={vi.fn().mockResolvedValue(undefined)}
        onOpenAppDetailsSettings={vi.fn().mockResolvedValue(undefined)}
        onStartOverlay={vi.fn().mockResolvedValue(undefined)}
        onStopOverlay={vi.fn().mockResolvedValue(undefined)}
        onOpenInstagram={vi.fn().mockResolvedValue(undefined)}
        onBrowserScreenScan={onScan}
        onNavigateTab={vi.fn()}
      />,
    );

    expect(screen.getByRole('link', { name: /Android-APK laden/i })).toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: /Bildschirm-Fenster scannen/i }));
    expect(onScan).toHaveBeenCalledTimes(1);
  });
});
