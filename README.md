# zSilence GE

Grand Exchange helper for RuneLite. Free, in English and Spanish.

- **Slots**: your offers, how much is filled, how long they have been there and whether your price is still good. The Grand Exchange window shows it in colours too, with the advice when you point at a slot.
- **Search**: the price of any item without leaving the game, with a chart of the last day, week or month (with the prices to buy and sell at, your own offer, the lowest, the highest and the averages), the buy limit and when it resets.
- **Flips**: ideas for your money, with the 2% tax and the buy limit already counted, the best items for High Alchemy right now, and your favourite items.
- **What each purchase is for**: resell it, High Alchemy or keep it for yourself. What you keep counts as neither profit nor loss, and what you alch counts without tax once you press *Already alched*.
- **Profit**: what you have made in this session, today, in 7 days, in 30 days and in total, per hour and over what you spent, with the sales of each item. If you sell something you did not buy with the plugin on, write what it cost you (or that you got it yourself) and it counts too. Any sale can be left out. All your characters can be seen together.
- **Trades made without RuneLite**: open the history of the Grand Exchange and the plugin offers to add the ones it did not see.
- **Setting up an offer**: suggested price and quantity, the price to trade right away, the price that neither wins nor loses, the chart, how often that flip would have worked in the last 24 hours, what you would make reselling it or with High Alchemy, and a button to turn on an alert. A key of your choice can write the suggested number.
- **Your favourites in the game**: type 1 in the search of the Grand Exchange to list them.

The plugin never places, changes or cancels an offer. The suggested number is only written in the box when you click on it or press your key, and you confirm it yourself.

## Connecting to zsilence.com (optional)

Everything above works without connecting. If you press **Connect to zsilence.com**, your browser opens with an 8 character code and, once you accept, your offers are kept in *My trades* on the website, and alerts can reach your phone.

To use it on more devices (phone, another computer), press **Add another device** and type the new code there. All of them stay connected at the same time.

What is sent, and only after you connect: item, quantity, price, coins, times and status of each Grand Exchange offer, whether its alert is on, what you say each purchase is for, what you say a sale cost you or that it does not count, and a one-way hash of your account identifier, only to tell your characters apart. Your character name, email and password are never sent. As with any website, the server receives your IP address.

**Disconnect** stops it at any moment. The history can be deleted from the website (My trades, RuneLite plugin).

Prices come from the [OSRS Wiki real-time prices](https://oldschool.runescape.wiki/w/RuneScape:Real-time_Prices), requested directly from the plugin.

## Limits

Offers placed and collected while RuneLite is closed cannot be seen by the plugin until you open the history of the Grand Exchange, which only keeps the latest ones and does not say when they were.

## Development

`gradlew test` runs the tests and `gradlew run` opens RuneLite with the plugin (Java 11).