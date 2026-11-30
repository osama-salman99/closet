# Closet

closet.example.test: try outfits on a look-alike before wearing or buying them.

The owner's **twin** is an AI picture of someone with their build and looks, drawn from a written description
(no photo of the owner ever leaves the server). A **look** is the twin standing in a place, wearing the pieces
picked from the wardrobe. Every look in a place starts from the same picture of the twin there and changes only
the clothes, so two looks compare like two photos taken a minute apart.

## How a picture is made

- Cloudflare's own image model (FLUX.2 klein, 4B) on your Cloudflare account, through the small Worker in
  `cloudflare/worker.js` ("closet-ai"): the account's API token may not call the models itself. `cloudflare/deploy.sh`
  uploads it (run on the VPS as root).
- Cloudflare gives 10,000 "neurons" of model use a day for free, counted from midnight UTC, and refuses more
  after that: nothing is ever charged. A look costs about 110, so roughly 80 looks a day. The page shows what is left.
- The words sent are in `ai/Prompts.java`. The small model follows a garment's *words* for its colour more than
  its picture, so each garment's words name its colours plainly.

## The wardrobe

Each row of the fitting room (top, bottom, shoes, coat) ends in an Add card: a photo of the piece (from a shop's page
or taken at home), a name, and whether it is owned, ordered or a wish. The photo is kept for the looks to copy the
piece from; its card is the same piece redrawn flat on white. The main colour is read from the photo
(`ai/ColourNames.java`) and put first in the piece's words. With no free pictures left that day, or Cloudflare not
answering, the photo itself becomes the card, so a piece can always be added. The picked piece shows a button to
rename it, reword it or remove it; removing a piece removes the looks it was in.

## The spin

A finished look can be turned round once: a five-second clip from Google's video model (Gemini Omni Flash) on the
owner's own Google AI Studio key (`GEMINI_API_KEY` in `/root/.secrets/gemini.env`). This is the one part that costs
money, about 35 cents a clip, so the Spin button says the price before the second tap makes it, a look gets one clip
and keeps it, and no more than six are made in a day. The model only makes upright 9:16 video, so the middle of the
look goes out (`Spins.upright`) and the page plays the clip over the middle of the still picture. A clip takes about
half a minute: it is made in the background and the page asks every few seconds until it is there. Without the key
there is no Spin button.

## Where things live

| What | Where |
|---|---|
| Wardrobe, places, looks, today's use | PostgreSQL database `closet` |
| Every picture and clip | `/opt/closet/data/pictures` (shared by both running copies) |
| Worker address and token | `/root/.secrets/closet.env` (`CLOSET_AI_URL`, `CLOSET_AI_TOKEN`) |

The owner's description and any ready-made twin pictures are handed over on the server, never in this code:
put `words.txt` and `*.jpg` in `/opt/closet/data/twin-inbox/` and restart; they are taken in once.

## Who may do what

`closet:view` sees the closet and its pictures; `closet:edit` makes pictures and changes things. The owner holds both.

## Build

    ./gradlew clean build --parallel

Java 25, Spring Boot 4. The tests use an in-memory database and a stand-in for Cloudflare.
