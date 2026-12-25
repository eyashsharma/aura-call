# A relay of your own

Messages for your phone come over ntfy.sh, unless you have a relay. ntfy.sh is free and
needs no account, but it takes only so many messages from one internet address. Cloud
services share theirs, so a call from your main chat can be refused with HTTP 429. This
relay does the same work in your own free Cloudflare account, for your phone alone.

## Put it online

You need a free account at [Cloudflare](https://dash.cloudflare.com/sign-up) and one at
[GitHub](https://github.com/signup). A phone is enough, and no card is needed.

1. Tap this button, and sign in to Cloudflare:

   [![Deploy to Cloudflare](https://deploy.workers.cloudflare.com/button)](https://deploy.workers.cloudflare.com/?url=https://github.com/eyashsharma/aura-call/tree/main/relay)

2. Cloudflare asks to connect GitHub, because it puts a copy of this folder there. Allow
   it, and leave the names as they are.
3. Tap the button that deploys, and wait until it is finished, about two minutes.
4. Open the address that it shows. It looks like `https://aura-relay.your-name.workers.dev`,
   and the page says "The Aura Call relay is running." Look once over Wi-Fi and once over
   mobile data, because some networks block such addresses.
5. In Aura Call: Settings, More, Ring address. Enter that address under **Your own relay**
   and tap **Use this relay**. The line of Ring address then says "Connected over your relay".
6. If you have a main chat on the web, it has to reach the relay: add the address without
   `https://` to the allowed domains in the network settings of its environment. Then tap
   **Send a test** under Main chat. The chat gets the new address with it.

The phone has a new ring address now. Whatever used the old one needs the new one.

With a computer, `npm install` and `npx wrangler login` and `npm run deploy` in this folder
do the same as steps 1 to 3.

To go back to ntfy.sh, empty the field and tap **Use ntfy.sh**. To delete the relay, open it
in Cloudflare under Workers & Pages, Settings, Delete.

## What it does

- It speaks the small part of the ntfy protocol that the app uses, so the app treats both alike.
- It keeps a message for 24 hours. What came while the phone was away comes when it is back.
- It takes messages only for a phone that has listened there in the last 30 days, 500 a day
  for each phone, and up to 4096 bytes each. It has room for 20 phones.
- Like ntfy.sh, it could read calls and alarms. The answers of the main chat are encrypted.
  Its logs are off, because they would hold the ring address.

## Why it fits the free plan

Cloudflare's [free plan](https://developers.cloudflare.com/durable-objects/platform/pricing/)
has 100,000 requests, 13,000 GB-seconds and 100,000 written rows a day. A phone that listens
all day takes about 2,000 of the requests and 2,000 of the rows, for a sign of life every
45 seconds. Between those, the relay sleeps with the connection open, which Cloudflare does
not count as time. Even awake all day, its one Durable Object would take about 11,000
GB-seconds. The free plan does not turn into a paid one: at a limit the relay stops
until midnight UTC. Alarms on the phone ring in any case.

## Test it

    npm install
    npm test            # SLOW=1 npm test also waits for the signs of life

This runs the relay in Cloudflare's own runtime on your computer. Nothing goes online.
