import { describe, expect, it } from 'vitest';
import type { UserProfile } from '../types';
import { getDemoPosts } from './demoPosts';
import { analyzeLocallyFallback } from './localFallbackAnalyzer';

const sampleProfile: UserProfile = {
  favoriteFood: 'Steinofenpizza & Pasta',
  travelDestinations: 'Südtirol und Sizilien',
  hobbies: 'Rennrad & Kochen',
  styleAndColors: 'Schwarz und Terrakotta',
  aboutMeNotes: '',
  tone: 'casual',
  emojiLevel: 'subtle',
};

describe('localFallbackAnalyzer', () => {
  it('parses active food giveaway, extracts tagCount, tasks, and answers question from Steckbrief', () => {
    const now = new Date('2026-12-12T12:00:00Z');
    const demos = getDemoPosts(now);
    const result = analyzeLocallyFallback({
      captionText: demos[0].caption,
      imageCount: 0,
      profile: sampleProfile,
      now,
    });

    expect(result.isGiveaway).toBe(true);
    expect(result.status).toBe('active');
    expect(result.organizerHandle).toBe('@bella.cucina.muc');
    expect(result.tagCount).toBe(2);
    expect(result.storyIsOptional).toBe(true);
    expect(result.detectedQuestion).toBeTruthy();
    expect(result.commentBodies[0]).toContain('Steinofenpizza & Pasta');
    expect(result.tasks.some((t) => t.type === 'follow')).toBe(true);
    expect(result.tasks.some((t) => t.type === 'like')).toBe(true);
    expect(result.tasks.some((t) => t.type === 'save')).toBe(true);
    expect(result.tasks.some((t) => t.type === 'story' && t.optional)).toBe(true);
  });

  it('flags expired giveaway accurately', () => {
    const now = new Date('2026-12-12T12:00:00Z');
    const demos = getDemoPosts(now);
    const result = analyzeLocallyFallback({
      captionText: demos[1].caption,
      imageCount: 0,
      profile: sampleProfile,
      now,
    });

    expect(result.isGiveaway).toBe(true);
    expect(result.status).toBe('expired');
    expect(result.requiresDmShare).toBe(true);
  });

  it('rejects non-giveaway text cleanly', () => {
    const result = analyzeLocallyFallback({
      captionText: 'Schönes Wochenende aus München mit bestem Wetter!',
      imageCount: 0,
      profile: sampleProfile,
    });

    expect(result.isGiveaway).toBe(false);
  });

  it('invents 3 varied concrete answers when Steckbrief is empty', () => {
    const emptyProfile: UserProfile = {
      favoriteFood: '',
      travelDestinations: '',
      hobbies: '',
      styleAndColors: '',
      aboutMeNotes: '',
      tone: 'casual',
      emojiLevel: 'subtle',
    };
    const now = new Date('2026-12-12T12:00:00Z');
    const demos = getDemoPosts(now);
    const foodResult = analyzeLocallyFallback({
      captionText: demos[0].caption,
      imageCount: 0,
      profile: emptyProfile,
      now,
    });

    expect(foodResult.isGiveaway).toBe(true);
    expect(foodResult.detectedQuestion).toBeTruthy();
    expect(foodResult.commentBodies).toHaveLength(3);
    expect(new Set(foodResult.commentBodies).size).toBe(3);
    expect(foodResult.commentBodies.every((body) => body.trim().length > 8 && !body.includes('['))).toBe(true);

    const travelResult = analyzeLocallyFallback({
      captionText:
        '✈️ GEWINNSPIEL mit @reiselust.de! Folge uns, like den Post und verrate uns in den Kommentaren dein nächstes Traumziel! Teilnahmeschluss: 31.12.2026',
      imageCount: 0,
      profile: emptyProfile,
      now,
    });

    expect(travelResult.isGiveaway).toBe(true);
    expect(travelResult.detectedQuestion).toBeTruthy();
    expect(travelResult.commentBodies).toHaveLength(3);
    expect(new Set(travelResult.commentBodies).size).toBe(3);
  });

  it('detects Trade Republic stock/company giveaways and suggests matching companies', () => {
    const emptyProfile: UserProfile = {
      favoriteFood: '',
      travelDestinations: '',
      hobbies: '',
      styleAndColors: '',
      aboutMeNotes: '',
      tone: 'casual',
      emojiLevel: 'subtle',
    };
    const result = analyzeLocallyFallback({
      captionText:
        '📈 Trade Republic Gewinnspiel! Folge @traderepublic, like den Post und kommentiere, welche Aktie oder welches Unternehmen rund um KI & Chips dich gerade am meisten überzeugt! Teilnahmeschluss: 31.12.2026',
      imageCount: 0,
      profile: emptyProfile,
      now: new Date('2026-12-12T12:00:00Z'),
    });

    expect(result.isGiveaway).toBe(true);
    expect(result.detectedQuestion).toBeTruthy();
    expect(result.commentBodies).toHaveLength(3);
    expect(new Set(result.commentBodies).size).toBe(3);
    const joined = result.commentBodies.join(' ');
    expect(joined).toContain('NVIDIA');
    expect(joined).toContain('Microsoft');
    expect(joined).toContain('Alphabet');
  });
});
