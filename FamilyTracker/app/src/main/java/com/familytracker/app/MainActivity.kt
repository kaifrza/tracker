package com.familytracker.app

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.text.InputType
import android.view.View
import android.widget.*
import com.google.firebase.auth.FirebaseAuth

class MainActivity : Activity() {
    private val auth by lazy { FirebaseAuth.getInstance() }
    private lateinit var email: EditText
    private lateinit var pass: EditText
    private lateinit var msg: TextView
    private lateinit var rbParent: RadioButton

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        val p = Prefs(this)
        if (auth.currentUser != null && p.role.isNotEmpty()) { go(p.role); return }

        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(40), dp(24), dp(24))
        }
        col.addView(TextView(this).apply { text = "Family Tracker"; textSize = 26f })
        col.addView(TextView(this).apply {
            text = "Dono phones par SAME email/password se login karo."
            setPadding(0, dp(8), 0, dp(16))
        })
        email = EditText(this).apply { hint = "Email"; inputType = InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS or InputType.TYPE_CLASS_TEXT }
        pass = EditText(this).apply { hint = "Password (6+)"; inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD }
        col.addView(email); col.addView(pass)

        rbParent = RadioButton(this).apply { text = "Ye PARENT phone hai (A)"; id = View.generateViewId(); isChecked = true }
        val rbChild = RadioButton(this).apply { text = "Ye CHILD phone hai (B)"; id = View.generateViewId() }
        col.addView(RadioGroup(this).apply { addView(rbParent); addView(rbChild) })

        col.addView(Button(this).apply { text = "Login"; setOnClickListener { sign(false) } })
        col.addView(Button(this).apply { text = "Naya account banao"; setOnClickListener { sign(true) } })
        msg = TextView(this)
        col.addView(msg)
        setContentView(ScrollView(this).apply { addView(col) })
    }

    private fun sign(create: Boolean) {
        val e = email.text.toString().trim()
        val pw = pass.text.toString()
        if (e.isEmpty() || pw.length < 6) { msg.text = "Email aur 6+ character password daalo"; return }
        msg.text = "Please wait..."
        val t = if (create) auth.createUserWithEmailAndPassword(e, pw) else auth.signInWithEmailAndPassword(e, pw)
        t.addOnSuccessListener {
            val role = if (rbParent.isChecked) "parent" else "child"
            Prefs(this).role = role
            go(role)
        }.addOnFailureListener { msg.text = "Error: ${it.message}" }
    }

    private fun go(role: String) {
        startActivity(Intent(this, if (role == "parent") ParentActivity::class.java else ChildActivity::class.java))
        finish()
    }
}
