package org.foxgirls.tenko.ui

import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.foundation.background
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import org.foxgirls.tenko.data.Repo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
fun Login(adding: Boolean = false) {
  var url by rememberSaveable { mutableStateOf("") }
  var home by rememberSaveable { mutableStateOf("") }
  var user by rememberSaveable { mutableStateOf("") }
  // Not kept when the system stops the app.
  var password by remember { mutableStateOf("") }
  var headers by rememberSaveable { mutableStateOf("") }
  var more by rememberSaveable { mutableStateOf(false) }
  var busy by remember { mutableStateOf(false) }
  var error by remember { mutableStateOf<String?>(null) }
  val scope = rememberCoroutineScope()
  fun go() {
    if (busy) return
    busy = true
    error = null
    scope.launch {
      try {
        val h = headers.lines().filter { ':' in it }.associate { it.substringBefore(':').trim() to it.substringAfter(':').trim() }.filterKeys { it.isNotEmpty() }
        Repo.signIn(Repo.SignIn(url, home, user, password, h))
      } catch (e: CancellationException) { throw e } catch (e: Exception) { error = e.message ?: "That did not work." }
      busy = false
    }
  }
  Column(Modifier.fillMaxSize()) {
    if (adding) Title("Add a server", back = true)
    Column(Modifier.fillMaxSize().then(if (adding) Modifier else Modifier.statusBarsPadding()).imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp).padding(bottom = if (adding) LocalChrome.current + 20.dp else 40.dp).wrapContentWidth().widthIn(max = 480.dp).fillMaxWidth()) {
      if (!adding) Column(Modifier.padding(top = 72.dp, bottom = 32.dp)) {
        Rise(0) {
          Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.background(c.lamp, androidx.compose.foundation.shape.RoundedCornerShape(4.dp)).padding(horizontal = 9.dp, vertical = 10.dp).clearAndSetSemantics {}) {
              for (sign in listOf("天", "狐")) Text(sign, style = T.title.copy(fontWeight = FontWeight.Bold, localeList = JAPANESE), color = androidx.compose.ui.graphics.Color(0xFF141312))
            }
            Text("Tenko", Modifier.padding(start = 16.dp).semantics { heading() }, style = T.display.copy(fontSize = androidx.compose.ui.unit.TextUnit(40f, androidx.compose.ui.unit.TextUnitType.Sp), lineHeight = androidx.compose.ui.unit.TextUnit(46f, androidx.compose.ui.unit.TextUnitType.Sp)))
          }
        }
        Rise(1) { Text("Sign in to your Navidrome server to listen to your own records.", Modifier.padding(top = 18.dp), color = c.soft) }
      }
      Rise(2) {
        Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
          Field(url, { url = it }, "Address", hint = "music.example.com", keyboard = KeyboardType.Uri)
          Field(user, { user = it }, "Username", keyboard = KeyboardType.Ascii)
          Field(password, { password = it }, "Password", keyboard = KeyboardType.Password, action = ImeAction.Go, onAction = ::go, visual = PasswordVisualTransformation())
          AnimatedVisibility(more) {
            Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
              Column {
                Field(home, { home = it }, "Address at home", hint = "192.168.1.10:4533", keyboard = KeyboardType.Uri)
                Text("Tried first, for when you are in the same network.", Modifier.padding(top = 6.dp), style = T.small, color = c.soft)
              }
              Column {
                Field(headers, { headers = it }, "Extra headers", hint = "Name: value", single = false, action = ImeAction.Default)
                Text("One in each line, if a proxy in front of the server asks for them.", Modifier.padding(top = 6.dp), style = T.small, color = c.soft)
              }
            }
          }
          AnimatedVisibility(error != null) { Text(error.orEmpty(), Modifier.semantics { liveRegion = LiveRegionMode.Assertive }, color = c.destructive) }
          Button("Sign in", Modifier.fillMaxWidth(), busy = busy, onClick = ::go)
          Text(if (more) "Fewer options" else "Address at home, extra headers", Modifier.align(Alignment.CenterHorizontally).press { more = !more }.padding(10.dp), style = T.small, color = c.soft)
        }
      }
    }
  }
}
