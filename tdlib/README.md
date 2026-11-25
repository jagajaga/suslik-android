# tdlib (object model only)

`TdApi.java` is the TDLib-generated object model, vendored from
[TGX-Android/tdlib](https://github.com/TGX-Android/tdlib) at the commit in `version.txt`
(Boost Software License 1.0, see `LICENSE_1_0.txt`). The only change is that
`TdApi.Object#toString()` and `TdApi.Function#toString()` are implemented in Java
(`TdApiStringifier`) instead of in the native library.

There is no native TDLib in Suslik. `org.drinkless.tdlib.Client` is implemented in the
`:sus` module and talks to the Suslik gateway instead of Telegram.
