import { fireEvent, render, screen } from '@testing-library/react';
import { describe, expect, it, vi } from 'vitest';
import * as nativeShare from '../lib/nativeShare';
import { FloatingAssistCard } from './FloatingAssistCard';

describe('FloatingAssistCard', () => {
  it('renders Android overlay onboarding and start flow when running in native Android', () => {
    vi.spyOn(nativeShare, 'isNativeAndroid').mockReturnValue(true);
    const onRequestPermission = vi.fn().mockResolvedValue(undefined);
    const onStartOverlay = vi.fn().mockResolvedValue(undefined);

    const { rerender } = render(
      <FloatingAssistCard
        overlayStatus={{ supported: true, canDrawOverlays: false, isRunning: false }}
        hasApiKey={true}
        isBusy={false}
        onRequestOverlayPermission={onRequestPermission}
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

    rerender(
      <FloatingAssistCard
        overlayStatus={{ supported: true, canDrawOverlays: true, isRunning: false }}
        hasApiKey={true}
        isBusy={false}
        onRequestOverlayPermission={onRequestPermission}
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

  it('shows active controls when overlay service is running', () => {
    vi.spyOn(nativeShare, 'isNativeAndroid').mockReturnValue(true);
    const onOpenInstagram = vi.fn().mockResolvedValue(undefined);
    const onStopOverlay = vi.fn().mockResolvedValue(undefined);

    render(
      <FloatingAssistCard
        overlayStatus={{ supported: true, canDrawOverlays: true, isRunning: true }}
        hasApiKey={true}
        isBusy={false}
        onRequestOverlayPermission={vi.fn().mockResolvedValue(undefined)}
        onStartOverlay={vi.fn().mockResolvedValue(undefined)}
        onStopOverlay={onStopOverlay}
        onOpenInstagram={onOpenInstagram}
        onBrowserScreenScan={vi.fn().mockResolvedValue(undefined)}
        onNavigateTab={vi.fn()}
      />,
    );

    expect(screen.getByText('Aktiv')).toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: /Zu Instagram wechseln/i }));
    expect(onOpenInstagram).toHaveBeenCalledTimes(1);

    fireEvent.click(screen.getByRole('button', { name: /Schwebenden Knopf beenden/i }));
    expect(onStopOverlay).toHaveBeenCalledTimes(1);
  });

  it('shows APK download and optional browser screen scan outside native Android', () => {
    vi.spyOn(nativeShare, 'isNativeAndroid').mockReturnValue(false);
    vi.spyOn(nativeShare, 'canBrowserDisplayCapture').mockReturnValue(true);
    const onScan = vi.fn().mockResolvedValue(undefined);

    render(
      <FloatingAssistCard
        overlayStatus={{ supported: false, canDrawOverlays: false, isRunning: false }}
        hasApiKey={true}
        isBusy={false}
        onRequestOverlayPermission={vi.fn().mockResolvedValue(undefined)}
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
