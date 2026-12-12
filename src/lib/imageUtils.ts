import type { UploadedImage } from '../types';
import { createId } from './storage';

function loadImageElement(src: string): Promise<HTMLImageElement> {
  return new Promise((resolve, reject) => {
    const img = new Image();
    img.onload = () => resolve(img);
    img.onerror = () => reject(new Error('Bild konnte nicht geladen werden.'));
    img.src = src;
  });
}

function readBlobAsDataUrl(blob: Blob): Promise<string> {
  return new Promise((resolve, reject) => {
    const reader = new FileReader();
    reader.onload = () => {
      if (typeof reader.result === 'string') {
        resolve(reader.result);
      } else {
        reject(new Error('Bilddaten ungültig.'));
      }
    };
    reader.onerror = () => reject(new Error('Fehler beim Lesen der Bilddatei.'));
    reader.readAsDataURL(blob);
  });
}

export async function compressImageToJpegBase64(
  fileOrBlob: Blob,
  maxDim = 1600,
  quality = 0.84,
  name?: string,
): Promise<UploadedImage> {
  const dataUrl = await readBlobAsDataUrl(fileOrBlob);
  const img = await loadImageElement(dataUrl);

  const width = img.naturalWidth || img.width || 1080;
  const height = img.naturalHeight || img.height || 1920;
  const scale = Math.min(1, maxDim / Math.max(width, height));
  const targetWidth = Math.max(1, Math.round(width * scale));
  const targetHeight = Math.max(1, Math.round(height * scale));

  const canvas = document.createElement('canvas');
  canvas.width = targetWidth;
  canvas.height = targetHeight;

  const ctx = canvas.getContext('2d');
  if (!ctx) {
    const base64Only = dataUrl.split(',')[1] ?? '';
    return {
      id: createId('img'),
      mimeType: 'image/jpeg',
      base64: base64Only,
      previewDataUrl: dataUrl,
      name,
    };
  }

  ctx.fillStyle = '#ffffff';
  ctx.fillRect(0, 0, targetWidth, targetHeight);
  ctx.drawImage(img, 0, 0, targetWidth, targetHeight);

  const jpegDataUrl = canvas.toDataURL('image/jpeg', quality);
  const base64 = jpegDataUrl.split(',')[1] ?? '';

  return {
    id: createId('img'),
    mimeType: 'image/jpeg',
    base64,
    previewDataUrl: jpegDataUrl,
    name,
  };
}

export function base64JpegToUploadedImage(base64: string, name?: string): UploadedImage {
  const cleanBase64 = base64.replace(/^data:image\/[^;]+;base64,/, '');
  return {
    id: createId('img'),
    mimeType: 'image/jpeg',
    base64: cleanBase64,
    previewDataUrl: `data:image/jpeg;base64,${cleanBase64}`,
    name,
  };
}
