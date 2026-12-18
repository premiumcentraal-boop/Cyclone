package com.cyclone.mobile.gateway

import android.app.KeyguardManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import com.cyclone.mobile.ui.v32.CycloneTheme
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning
import java.io.IOException
import java.security.GeneralSecurityException
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import javax.net.ssl.HttpsURLConnection

/** Local review only. A QR / pasted invite is text, never an exported Intent. */
class TelepathicDistanceActivity : ComponentActivity() {
    private enum class Phase { ENTER, REVIEW, JOIN, COMPARE, WAIT, PAIRED }
    private val worker = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private val busy = AtomicBoolean()
    private var doing by mutableStateOf(false)
    private var phase by mutableStateOf(Phase.ENTER)
    private var pasted by mutableStateOf("")
    private var typedCode by mutableStateOf("")
    private var peer by mutableStateOf("")
    private var origin by mutableStateOf("")
    private var keyHint by mutableStateOf("")
    private var compare by mutableStateOf("")
    private var note by mutableStateOf("")
    private var confirmRemove by mutableStateOf(false)
    private var reviewed: TelepathicDistance.Invite? = null
    @Volatile private var focused = false
    @Volatile private var resumed = false
    @Volatile private var flow: Flow? = null

    private class Flow(val invite: TelepathicDistance.Invite) : TelepathicDistanceHttp.Guard {
        val http=TelepathicDistanceHttp(invite.relay,invite.sid,invite.token(true))
        lateinit var phone: TelepathicDistance.Phone
        var attempted=false
        var joined=false
        var readyCode: String?=null
        var approval: ByteArray?=null
        var abortProof: ByteArray?=null
        var sentApproval=false
        @Volatile var present=false
        @Volatile var stopped=false
        @Volatile var installed=false
        private var connection: HttpsURLConnection?=null
        @Synchronized override fun opened(c: HttpsURLConnection) {
            if (stopped || !present || seconds()>=invite.expires) throw IOException("Pairing is no longer visible")
            connection=c
        }
        @Synchronized override fun closed(c: HttpsURLConnection) { if(connection===c) connection=null }
        @Synchronized fun suspendTransport() {
            present=false
            connection?.let { socket -> cancelIo.execute { runCatching { socket.disconnect() } } }
            connection=null
        }
        @Synchronized fun preventCommit() { stopped=true;suspendTransport() }
        fun erase() {
            if(this::phone.isInitialized)phone.close() else invite.close()
            approval?.fill(0)
            abortProof?.fill(0)
        }
    }
    private companion object {
        fun seconds() = System.currentTimeMillis()/1000
        val cancelIo=Executors.newSingleThreadExecutor()
    }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        window.decorView.importantForAutofill=View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
        setContent { CycloneTheme(glass=false) { Content() } }
    }
    override fun onResume() {
        super.onResume()
        resumed=true
        refreshPresence()
        if (phase == Phase.ENTER || phase == Phase.PAIRED) checkSavedConnection()
    }
    override fun onPause() { resumed=false;refreshPresence();super.onPause() }
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        focused=hasFocus
        refreshPresence()
    }
    private fun visibleOwner() = resumed && focused &&
        lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) &&
        getSystemService(KeyguardManager::class.java)?.isDeviceLocked==false
    private fun refreshPresence() {
        val f=flow ?: return
        val visible = resumed && focused
        if (visible && !f.stopped) {
            f.present=true
            main.removeCallbacks(tick);main.post(tick)
        } else { main.removeCallbacks(tick);f.suspendTransport() }
    }
    override fun onDestroy() {
        main.removeCallbacks(tick)
        abandon(changeUi=false)
        worker.shutdown()
        super.onDestroy()
    }
    private val tick = object: Runnable {
        override fun run() {
            val f=flow ?: return
            if (f.stopped || !f.present)return
            if(seconds()>=f.invite.expires){abandon("This invite expired. Create a fresh one in Workbench.");return}
            if(phase==Phase.JOIN || phase==Phase.WAIT)io { advance(f) }
            main.postDelayed(this,1800)
        }
    }
    private fun io(action: () -> Unit) {
        if(!busy.compareAndSet(false,true))return
        doing=true
        worker.execute {
            try { action() }
            catch(_: Exception){show { note="Couldn’t continue. Check the relay and create a fresh invite if needed." }}
            finally {busy.set(false);show {doing=false}}
        }
    }
    private fun show(op: ()->Unit){main.post {if(!isDestroyed)op()}}
    private fun error(f: Flow,message: String){show {if(flow===f)abandon(message)}}
    private fun review(code: String){
        if(phase!=Phase.ENTER || busy.get())return
        val value=runCatching { TelepathicDistance.fromLink(code.trim(),seconds()) }.getOrNull()
        pasted=""
        if(value==null){note="Invalid or expired invite. Create a fresh one in Workbench.";return}
        reviewed?.close()
        reviewed=value
        peer=value.pc;origin=value.relay;keyHint=value.fingerprint
        note="";phase=Phase.REVIEW
    }
    private fun scan(){
        if(!visibleOwner() || phase!=Phase.ENTER)return
        val options=GmsBarcodeScannerOptions.Builder().setBarcodeFormats(Barcode.FORMAT_QR_CODE).build()
        GmsBarcodeScanning.getClient(this,options).startScan()
            .addOnSuccessListener(this){ result -> main.postDelayed({review(result.rawValue.orEmpty())},250) }
            .addOnFailureListener(this){note="Camera scan unavailable. Paste the invitation instead."}
    }
    private fun join(){
        if(!visibleOwner() || phase!=Phase.REVIEW || busy.get())return
        val invite=reviewed ?: return
        if(seconds()>=invite.expires){abandon("This invite expired.");return}
        val f=runCatching{Flow(invite)}.getOrNull() ?: run {abandon("Invalid relay.");return}
        reviewed=null;flow=f;phase=Phase.JOIN;note=""
        refreshPresence()
    }
    private fun prepare(f: Flow) {
        val phone=android.os.Build.MODEL.replace(Regex("[^A-Za-z0-9 ._-]")," ").trim()
            .trimStart('.','-','_').take(48).ifBlank{"Android phone"}
        synchronized(GatewayV33TrustManager) {
            val identity=AndroidGatewayPhoneIdentity(applicationContext)
            f.phone=TelepathicDistance.Phone(f.invite,phone,identity.publicKeyBase64,identity::signTelepathic,seconds())
        }
    }
    private fun advance(f: Flow) {
        if(!f.present || f.stopped || f.installed)return
        try {
            if (!f.joined) {
                if(!f.attempted) prepare(f)
                f.attempted=true
                f.http.put("join",f.phone.join(seconds()),f)
                f.joined=true
            }
            if(f.readyCode==null){
                val proof=f.http.fetch("pc-proof",f) ?: return
                val code=f.phone.checkProof(proof,seconds())
                f.readyCode=code
                show {if(flow===f){phase=Phase.COMPARE;compare=code;note=""}}
            }
            if(f.approval!=null && !f.sentApproval){
                f.http.put("phone-ok",checkNotNull(f.approval),f)
                f.sentApproval=true
                show {if(flow===f){phase=Phase.WAIT;note=""}}
            }
            if(f.sentApproval){
                val accepted=f.http.fetch("pc-ok",f) ?: return
                synchronized(f) {
                    if(f.stopped||!f.present||seconds()>=f.invite.expires)return
                    f.phone.finish(accepted,seconds()).use { link ->
                        try { TelepathicDistanceLinks.install(applicationContext,link) }
                        catch (e: Exception) {
                            // If the peer is already committed and local durable storage
                            // failed, retire the mailbox rather than expose a ghost pairing.
                            runCatching { f.http.put("revoke",TelepathicDistance.revocation(link.root,true,link.binding),f) }
                            throw e
                        }
                    }
                    f.installed=true
                }
                show {
                    if(flow===f){
                        flow=null;main.removeCallbacks(tick);f.preventCommit();f.erase()
                        typedCode="";compare="";phase=Phase.PAIRED;note=""
                    }
                }
            }
        } catch (e: TelepathicDistanceHttp.Refused) {
            if(e.gone() || e.status==409)error(f,"This invite is unavailable or already claimed. Make a new one.")
            else show {if(flow===f && f.present)note="Waiting for the approved relay. You can cancel at any time."}
        } catch (_: GeneralSecurityException) {
            error(f,"The pairing proof did not match. Nothing was linked.")
        } catch (_: IOException) {
            show {if(flow===f && f.present)note="Waiting for the approved relay."}
        } catch (_: Exception) {
            error(f,"Could not securely save the pairing. Nothing was linked here.")
        }
    }
    private fun approve(){
        if(!visibleOwner() || phase!=Phase.COMPARE || busy.get())return
        val f=flow ?: return
        val code=typedCode;typedCode=""
        io {
            try {
                f.approval=f.phone.approve(code,seconds())
                f.abortProof=f.phone.pendingRevocation()
            }
            catch (_: GeneralSecurityException){
                if(f.phone.lockedOut())error(f,"Too many mismatches. Create a new invite.")
                else show {if(flow===f)note="Codes don’t match. Check the code on your Workbench."}
                return@io
            }
            show {if(flow===f){phase=Phase.WAIT;note="Waiting for Workbench’s approval."}}
            advance(f)
        }
    }
    private fun abandon(message: String="",changeUi: Boolean=true){
        val f=flow
        flow=null;main.removeCallbacks(tick)
        f?.preventCommit()
        reviewed?.close();reviewed=null
        if(f!=null)worker.execute{
            try {
                if(f.installed) {
                    if(changeUi)TelepathicDistanceLinks.revoke(applicationContext,f.invite.sid)
                } else if(f.joined && (seconds()<f.invite.expires || f.abortProof!=null)) {
                    // A phone can cancel after both wire approvals arrive but before
                    // committing its own vault. Try cancel first, then retire the
                    // active mailbox with the already-derived role proof if necessary.
                    val deleted=runCatching { f.http.cancel(null) }.isSuccess
                    if(!deleted)f.abortProof?.let { runCatching { f.http.put("revoke",it,null) } }
                }
            } finally {f.erase()}
        }
        if(changeUi){phase=Phase.ENTER;pasted="";typedCode="";compare="";peer="";origin="";keyHint="";note=message}
    }
    private fun checkSavedConnection() {
        if (phase != Phase.ENTER && phase != Phase.PAIRED) return
        io {
            val app = applicationContext
            val saved = TelepathicDistanceLinks.refreshSaved(app) ?: return@io
            show { if (phase == Phase.ENTER || phase == Phase.PAIRED) { peer=saved.pc;origin=saved.origin;phase=Phase.PAIRED } }
            TelepathicDistanceLinks.checkConnection(app) { !resumed }
        }
    }

    private fun remove(){
        if(!visibleOwner() || phase!=Phase.PAIRED || busy.get())return
        confirmRemove=false
        io {
            TelepathicDistanceLinks.revoke(applicationContext)
            show {phase=Phase.ENTER;peer="";origin="";note="Summary sharing stopped on this phone."}
        }
    }
    @Composable private fun LastVerified(status: DistanceConnectionStatus) {
        status.lastVerifiedAtMs?.let { receipt ->
            Text("Last verified sync: " + java.text.DateFormat.getDateTimeInstance().format(java.util.Date(receipt)))
        }
    }

    @Composable private fun Content() {
        BackHandler { finish() }
        val linkStatus by TelepathicDistanceLinks.status.collectAsState()
        LaunchedEffect(linkStatus.condition) {
            if (linkStatus.condition == DistanceConnectionCondition.REVOKED && phase == Phase.PAIRED) {
                phase=Phase.ENTER;peer="";origin=""
            }
        }
        Surface(modifier=Modifier.fillMaxSize(),color=MaterialTheme.colorScheme.background){
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),verticalArrangement=Arrangement.spacedBy(14.dp)){
                TextButton(onClick={finish()}){Text("Back to PC Gateway")}
                Text("Pair over internet",style=MaterialTheme.typography.headlineMedium)
                Text("Encrypted run summaries only",style=MaterialTheme.typography.labelLarge,color=MaterialTheme.colorScheme.primary)
                if(phase==Phase.ENTER){
                    Text(linkStatus.headline())
                    if (linkStatus.condition == DistanceConnectionCondition.REVOKED) LastVerified(linkStatus)
                    Text("On your trusted Workbench, create a five-minute invite under Telepathic. Scan it here or paste it. No USB cable needed.")
                    OutlinedTextField(pasted,{if(it.length<=1800)pasted=it},Modifier.fillMaxWidth(),
                        singleLine=true,label={Text("Private invite")},visualTransformation=PasswordVisualTransformation(),
                        keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Password))
                    Button(onClick={review(pasted)},enabled=!doing && pasted.isNotBlank()){Text("Review invite")}
                    OutlinedButton(onClick={scan()},enabled=!doing){Text("Scan invite QR")}
                }else{
                    Card(Modifier.fillMaxWidth()){
                        Column(Modifier.padding(16.dp),verticalArrangement=Arrangement.spacedBy(6.dp)){
                            Text(peer,style=MaterialTheme.typography.titleLarge)
                            Text(origin,style=MaterialTheme.typography.bodyMedium)
                            if(phase==Phase.REVIEW)Text("Workbench fingerprint: "+keyHint,style=MaterialTheme.typography.bodySmall)
                        }
                    }
                    when(phase){
                        Phase.REVIEW -> {
                            Text("Only the status, duration and an ID for new completed runs can leave this phone. No screen, prompt, files or controls.")
                            Text("Continue only if this is your relay and you can verify the code on the named Workbench.")
                            Button(onClick={join()},enabled=!doing){Text("Trust this relay and compare")}
                        }
                        Phase.JOIN -> Text("Verify the Workbench’s identity. Keep both screens open.")
                        Phase.COMPARE -> {
                            Text(compare.chunked(3).joinToString(" "),style=MaterialTheme.typography.displaySmall)
                            Text("Check that Workbench shows the same code. Enter its six digits below. The code is not an invite.")
                            OutlinedTextField(typedCode,{ if(it.length<=6 && it.all { c-> c in '0'..'9' })typedCode=it },
                                keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.NumberPassword),
                                singleLine=true,label={Text("Code shown on Workbench")})
                            Button(onClick={approve()},enabled=!doing && typedCode.length==6){Text("Approve summary sync")}
                        }
                        Phase.WAIT -> Text("Waiting for both approvals. Run summaries are not sent yet.")
                        Phase.PAIRED -> {
                            Text(linkStatus.headline(),style=MaterialTheme.typography.titleMedium)
                            LastVerified(linkStatus)
                            Text("Only encrypted summaries for newly finished runs go through the relay. A reachable relay does not confirm Workbench is online.")
                            OutlinedButton(onClick={checkSavedConnection()},enabled=!doing){Text("Check relay")}
                            OutlinedButton(onClick={confirmRemove=true},enabled=!doing){Text("Remove pairing")}
                        }
                        else -> Unit
                    }
                    if(phase!=Phase.PAIRED)TextButton(onClick={abandon("Pairing cancelled.")}){Text("Cancel")}
                }
                if(note.isNotBlank())Text(note,style=MaterialTheme.typography.bodySmall)
                if(confirmRemove)AlertDialog(onDismissRequest={confirmRemove=false},
                    title={Text("Remove internet pairing?")},
                    text={Text("Sharing stops on this phone and its pending summaries are deleted. Workbench is notified if the relay is reachable. USB pairings stay unchanged.")},
                    confirmButton={TextButton(onClick={remove()}){Text("Remove")}},
                    dismissButton={TextButton(onClick={confirmRemove=false}){Text("Keep pairing")}})
            }
        }
    }
}
