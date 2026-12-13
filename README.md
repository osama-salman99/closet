# Closet

Try outfits on a look-alike before wearing or buying them. It runs at `closet.<your domain>`, behind the sign-in
of [auth-core](https://github.com/<owner>/auth-core).

The **twin** is an AI picture of someone with their build and looks, drawn from a written description
(no photo of the owner ever leaves the server). A **look** is the twin standing in a place, wearing the pieces
picked from the wardrobe. Every look in a place starts from the same picture of the twin there and changes only
the clothes, so two looks compare like two photos taken a minute apart.

## What it does

- Keeps a wardrobe of tops, bottoms, shoes and coats, each marked owned, ordered or a wish, added from a photo or a
  shop's link.
- Draws the twin wearing any mix of pieces in a place (street, office, evening), all from the same base picture.
- Puts two looks side by side, and shows what the wished-for pieces of an outfit cost together.
- Optionally turns a look into a short spinning clip (the one paid part).
- Shows how many free pictures and clips are left today.

## How it works

A Spring Boot service (Java 25) with a plain web page, PostgreSQL for the wardrobe and looks, and picture files on
disk. Pictures are drawn by an image model on your own Cloudflare account through a small Worker; spin clips come
from Google's video model on your own key. Shop pages are fetched with `curl`. Every login is checked with the
sign-in service (osmosis-auth). The details follow.

## How a picture is made

- Cloudflare's own image model (FLUX.2 klein, 4B) on your Cloudflare account, through the small Worker in
  `cloudflare/worker.js`: an account's API token may not call the models itself. `cloudflare/deploy.sh` uploads it
  and writes its address and token into Closet's settings file (its top says which settings it reads).
- Cloudflare gives 10,000 "neurons" of model use a day for free, counted from midnight UTC, and refuses more
  after that: nothing is ever charged. A look costs about 116, so roughly 86 looks a day. The page shows what is left.
- The words sent are in `ai/Prompts.java`. The small model follows a garment's *words* for its colour more than
  its picture, so each garment's words name its colours plainly.

## The wardrobe

On a phone the fitting room is one screen: the mirror with the looks beside it, then the outfit as five tiles (the
piece picked for top, bottom, shoes and coat, and the place). Tapping a tile shows its row; wider screens show every row
at once. The mirror's corner shows what the wished-for pieces of the outfit cost together.

Each row of the fitting room (top, bottom, shoes, coat) ends in an Add card: a photo of the piece (from a shop's page
or taken at home), a name, and whether it is owned, ordered or a wish. The photo is kept for the looks to copy the
piece from; its card is the same piece redrawn flat on white. The main colour is read from the photo
(`ai/ColourNames.java`) and put first in the piece's words. With no free pictures left that day, or Cloudflare not
answering, the photo itself becomes the card, so a piece can always be added. The picked piece shows a button to
rename it, reword it or remove it; removing a piece removes the looks it was in.

Pasting a shop's link into the Add sheet fills in the name, price, shop and photo from that page (`ShopLink.java`). The
page is fetched with curl, which shops' bot guards let through where Java's own client gets a 403, and only from a
public address: the name is looked up once, checked, and curl is pinned to that very address. A shop that refuses
says so, and a photo can still be added by hand.

Two looks can be put side by side (the button at the mirror's bottom left). A clip of a look also turns under a
sideways finger: the page seeks the clip to the angle the finger asks for.

## What a day allows

Outfit pictures are free up to Cloudflare's daily 10,000 units; a look is counted as 116 of them (`Allowance.PER_LOOK`),
so about 86 a day, and pieces' photos are sent at 512 pixels at most to keep it that low. The top bar shows how many
outfits are left; tapping it opens the day's figures, with the turning videos left, their price, and how many were
made and what they cost this month (counted from the `spins-<date>` settings).

## The spin

A finished look can be turned round once: a five-second clip from Google's video model (Gemini Omni Flash) on your
own Google AI Studio key (`GEMINI_API_KEY`). This is the one part that costs
money, about 35 cents a clip, so the Spin button says the price before the second tap makes it, a look gets one clip
and keeps it, and no more than six are made in a day. The model only makes upright 9:16 video, so the middle of the
look goes out (`Spins.upright`) and the page plays the clip over the middle of the still picture. A clip takes about
half a minute: it is made in the background and the page asks every few seconds until it is there. Without the key
there is no Spin button.

## Where things live

| What | Where |
|---|---|
| Wardrobe, places, looks, today's use | PostgreSQL database `closet` |
| Every picture and clip | `<data dir>/pictures`, shared by both running copies |

The twin's picture is handed over on the server, never in this code: put it as a `.jpg` in `<data dir>/twin-inbox/`
and restart; it is taken in once. A ready-made picture of that twin standing in a place goes in
`<data dir>/place-inbox/` as `street.jpg`, `office.jpg` or `evening.jpg`: at the next start it becomes that place's
picture, and Closet does not draw over it. A new Closet starts with those three places and an empty wardrobe.

## Who may do what

`closet:view` sees the closet and its pictures; `closet:edit` makes pictures and changes things. The owner holds both.

## Running

Java 25 and Spring Boot 4, with auth-core and version-core as submodules (`git clone --recurse-submodules`), and
`curl` on the server. Build with `./gradlew clean build --parallel`; the tests use an in-memory database and a
stand-in for Cloudflare. To start it, give it a PostgreSQL database and the settings below, then run
`java -jar build/libs/closet-1.0.0.jar`. Signing in needs osmosis-auth running too; its README shows how to run the
sign-in and the apps on one machine.

Settings, as environment variables:

| Setting | What it is |
|---|---|
| `BASE_DOMAIN` | Your domain; the sign-in page is `auth.<domain>` |
| `CLOSET_DB_URL` | PostgreSQL address (default `jdbc:postgresql://localhost:5432/closet`) |
| `CLOSET_DB_USER`, `CLOSET_DB_PASSWORD` | Its login (user default `closet`) |
| `CLOSET_DATA_DIR` | Where pictures and the inboxes live (default `./data`) |
| `CLOSET_AI_URL`, `CLOSET_AI_TOKEN` | The Worker's address and token (`cloudflare/deploy.sh` makes both) |
| `GEMINI_API_KEY` | Optional: Google AI Studio key for the paid spin clips |
| `CLOSET_SPIN_PRICE` | The price the Spin button shows (default `$0.35`) |
| `OSMOSIS_AUTH_URL` | Optional: where the sign-in page is, when not at `https://auth.<domain>/` |
| `CLOSET_TWIN_KEEP` | What of the twin every picture keeps (default `face, hair, body`; add what they always wear) |

The app listens on 127.0.0.1:8320 with its health check on 8321; put a web server with TLS in front.
Pushes to `master` build a release.

## Licence

MIT, see LICENSE.
