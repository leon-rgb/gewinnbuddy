export interface DemoPost {
  id: string;
  badge: string;
  title: string;
  caption: string;
  postUrl: string;
}

function formatGermanDate(date: Date): string {
  const day = String(date.getDate()).padStart(2, '0');
  const month = String(date.getMonth() + 1).padStart(2, '0');
  const year = date.getFullYear();
  return `${day}.${month}.${year}`;
}

export function getDemoPosts(now = new Date()): DemoPost[] {
  const activeDeadline = new Date(now.getTime() + 6 * 24 * 60 * 60 * 1000);
  const expiredDeadline = new Date(now.getTime() - 14 * 24 * 60 * 60 * 1000);

  return [
    {
      id: 'demo-food',
      badge: 'Aktiv · mit Frage',
      title: 'Feinkost-Box Gewinnspiel',
      postUrl: 'https://www.instagram.com/p/DEMO_FOOD_2026/',
      caption: `✨ GEWINNSPIEL ✨ @bella.cucina.muc verlost eine große Italienische Feinkost-Box im Wert von 120 €! 🍝🥂

So machst du mit:
1. Folge @bella.cucina.muc
2. Like & speichere diesen Beitrag
3. Verrate uns in den Kommentaren, was du am liebsten isst und markiere 2 Freunde!
Extralos: Teile den Beitrag in deiner Story & markiere uns.

Teilnahmeschluss ist der ${formatGermanDate(activeDeadline)} um 23:59 Uhr. Viel Glück! 🍀`,
    },
    {
      id: 'demo-expired',
      badge: 'Abgelaufen · Test',
      title: 'Abgelaufenes Reise-Gewinnspiel',
      postUrl: 'https://www.instagram.com/p/DEMO_EXPIRED_2026/',
      caption: `🌴 KURZURLAUB-VERLOSUNG 🌴
@alpen.auszeit verlost 2 Übernachtungen im Wellness-Chalet!
Folge @alpen.auszeit, like den Beitrag, sende ihn an 1 Freund per DM und verrate uns in den Kommentaren wohin du am liebsten reist + markiere 2 Freunde.
Teilnahmeschluss: ${formatGermanDate(expiredDeadline)} um 20:00 Uhr.`,
    },
  ];
}
