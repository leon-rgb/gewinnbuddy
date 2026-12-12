import { fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { beforeEach, describe, expect, it } from 'vitest';
import App from './App';

describe('GewinnBuddy App workflow', () => {
  beforeEach(() => {
    window.localStorage.clear();
  });

  it('supports adding friends, configuring Steckbrief, analyzing demo giveaway, and recording hourly limit', async () => {
    render(<App />);

    expect(screen.getByText('0 / 20 pro Std.')).toBeInTheDocument();
    const bottomNav = screen.getByRole('navigation', { name: /Hauptnavigation/i });

    // 1. Add friends via bulk import
    fireEvent.click(within(bottomNav).getByRole('button', { name: /Freunde/i }));
    fireEvent.click(screen.getByRole('button', { name: /Mehrere einfügen/i }));
    fireEvent.change(screen.getByLabelText(/Mehrere Accounts/i), {
      target: { value: '@anna_test, @max_test, @lisa_test' },
    });
    fireEvent.click(screen.getByRole('button', { name: /Alle Accounts übernehmen/i }));
    expect(screen.getByText('@anna_test')).toBeInTheDocument();
    expect(screen.getByText('@max_test')).toBeInTheDocument();

    // 2. Fill Steckbrief favoriteFood
    fireEvent.click(within(bottomNav).getByRole('button', { name: /Steckbrief/i }));
    fireEvent.change(screen.getByLabelText(/Lieblingsessen/i), {
      target: { value: 'Steinofenpizza & Pasta' },
    });

    // 3. Switch to Prüfen and run active Food Demo
    fireEvent.click(within(bottomNav).getByRole('button', { name: /Prüfen/i }));
    fireEvent.click(screen.getByRole('button', { name: /Feinkost-Box Gewinnspiel/i }));

    await waitFor(() => {
      expect(screen.getByText('Aktiv')).toBeInTheDocument();
    });

    const commentBox = screen.getByLabelText(/Fertiger Kommentar/i) as HTMLTextAreaElement;
    expect(commentBox.value).toContain('Steinofenpizza & Pasta');
    expect(commentBox.value).toContain('@anna_test');
    expect(commentBox.value).toContain('@lisa_test');

    // 4. Rotate friends
    fireEvent.click(screen.getByRole('button', { name: /Andere Freunde/i }));
    expect((screen.getByLabelText(/Fertiger Kommentar/i) as HTMLTextAreaElement).value).toContain(
      '@max_test',
    );

    // 5. Save participation and verify hourly limit counter increments to 1 / 20
    fireEvent.click(screen.getByRole('button', { name: /Als teilgenommen speichern/i }));
    expect(screen.getByText('1 / 20 pro Std.')).toBeInTheDocument();

    // 6. Verify entry appears in Verlauf
    fireEvent.click(within(bottomNav).getByRole('button', { name: /Verlauf/i }));
    expect(screen.getByText('@bella.cucina.muc')).toBeInTheDocument();
  });
});
