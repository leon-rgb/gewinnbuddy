import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { analyzeWithGemini, testGeminiConnection } from './geminiAnalyzer';
import * as nativeShare from './nativeShare';
import { DEFAULT_GEMINI_MODEL, DEFAULT_PROFILE, loadSettings } from './storage';

describe('geminiAnalyzer & model migration', () => {
  beforeEach(() => {
    window.localStorage.clear();
    vi.spyOn(nativeShare, 'isNativeAndroid').mockReturnValue(false);
  });

  afterEach(() => {
    vi.restoreAllMocks();
  });

  it('auto-migrates deprecated 2.x Gemini models in stored settings', () => {
    window.localStorage.setItem(
      'gewinnbuddy.settings.v1',
      JSON.stringify({ geminiApiKey: 'test-key', geminiModel: 'gemini-2.5-flash', maxPerHour: 20 }),
    );
    const loaded = loadSettings();
    expect(loaded.geminiModel).toBe(DEFAULT_GEMINI_MODEL);
  });

  it('skips thinking parts when parsing analyzeWithGemini JSON', async () => {
    const fetchSpy = vi.spyOn(globalThis, 'fetch').mockResolvedValue(
      new Response(
        JSON.stringify({
          candidates: [
            {
              content: {
                parts: [
                  { thought: true, text: 'Internal thinking...' },
                  {
                    text: JSON.stringify({
                      isGiveaway: true,
                      organizerHandle: '@pasta.club',
                      coHostHandles: [],
                      prize: 'Pizza-Ofen',
                      deadlineText: '20.12.2026',
                      deadlineIso: '2026-12-20T22:59:00Z',
                      postAgeHint: '',
                      status: 'active',
                      statusSummary: 'Läuft noch.',
                      tagCount: 2,
                      requiresDmShare: false,
                      dmShareCount: 0,
                      requiresStory: false,
                      storyIsOptional: false,
                      detectedQuestion: 'Was isst du am liebsten?',
                      profileMatchNote: 'Aus Steckbrief',
                      commentBodies: ['Am liebsten Pizza!'],
                      tasks: [{ type: 'like', label: 'Beitrag liken', optional: false }],
                    }),
                  },
                ],
              },
            },
          ],
        }),
        { status: 200 },
      ),
    );

    const analysis = await analyzeWithGemini({
      apiKey: '  AIzaTestKey \n',
      model: 'gemini-3.5-flash-lite',
      images: [],
      captionText: 'Gewinnspiel Pizza',
      profile: DEFAULT_PROFILE,
      now: new Date('2026-12-12T12:00:00Z'),
    });

    expect(fetchSpy).toHaveBeenCalledTimes(1);
    const [, init] = fetchSpy.mock.calls[0];
    const headers = init?.headers as Record<string, string> | undefined;
    expect(headers?.['x-goog-api-key']).toBe('AIzaTestKey');
    expect(analysis.isGiveaway).toBe(true);
    expect(analysis.prize).toBe('Pizza-Ofen');
    expect(analysis.commentBodies).toEqual(['Am liebsten Pizza!']);
  });

  it('auto-discovers working model via /v1beta/models on HTTP 404', async () => {
    const fetchSpy = vi
      .spyOn(globalThis, 'fetch')
      .mockResolvedValueOnce(
        new Response(JSON.stringify({ error: { message: 'Model not found' } }), { status: 404 }),
      )
      .mockResolvedValueOnce(
        new Response(
          JSON.stringify({
            models: [
              {
                name: 'models/gemini-4-hydrogen',
                supportedGenerationMethods: ['generateContent'],
              },
            ],
          }),
          { status: 200 },
        ),
      )
      .mockResolvedValueOnce(
        new Response(
          JSON.stringify({
            candidates: [{ content: { parts: [{ text: 'OK' }] } }],
          }),
          { status: 200 },
        ),
      );

    const result = await testGeminiConnection('AIzaTestKey', 'gemini-99-old');
    expect(result.ok).toBe(true);
    expect(result.resolvedModel).toBe('gemini-4-hydrogen');
    expect(result.message).toContain('gemini-4-hydrogen');
    expect(fetchSpy).toHaveBeenCalledTimes(3);
  });

  it('includes exact Google HTTP diagnostic message when all attempts fail', async () => {
    vi.spyOn(globalThis, 'fetch').mockResolvedValue(
      new Response(
        JSON.stringify({ error: { message: 'API key expired. Please renew the API key.' } }),
        { status: 400 },
      ),
    );

    const result = await testGeminiConnection('AIzaExpired', 'gemini-3.5-flash-lite');
    expect(result.ok).toBe(false);
    expect(result.message).toContain('HTTP 400');
    expect(result.message).toContain('API key expired');
  });
});
