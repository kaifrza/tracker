package com.familytracker.app

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.widget.*
import com.google.firebase.auth.FirebaseAuth

class MainActivity : Activity() {
    private val auth by lazy { FirebaseAuth.getInstance() }
    private lateinit var p: Pal
    private lateinit var email: EditText
    private lateinit var pass: EditText
    private lateinit var msg: TextView
    private lateinit var tabParent: TextView
    private lateinit var tabChild: TextView
    private var isParent = true

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        val pr = Prefs(this)
        if (auth.currentUser != null && pr.role.isNotEmpty()) { go(pr.role); return }
        p = Pal(this)

        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(22), dp(48), dp(22), dp(24))
        }
        col.addView(label("📍", 44f, p.text))
        col.addView(label("Family Tracker", 26f, p.text, true), lpm(top = 6))
        col.addView(label("Apne parivaar ka phone, apne control mein", 14f, p.sub), lpm(top = 4))

        val card = cardBox(p)
        card.addView(label("Dono phones par SAME email aur password", 13f, p.sub))
        email = input("Email", p, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS)
        pass = input("Password (6+ characters)", p, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD)
        card.addView(email, lpm(top = 12))
        card.addView(pass, lpm(top = 10))

        card.addView(label("Ye phone kaunsa hai?", 13f, p.sub), lpm(top = 16))
        val seg = LinearLayout(this).apply { background = rounded(p.field, 14); setPadding(dp(4), dp(4), dp(4), dp(4)) }
        tabParent = tab("Parent (A)") { isParent = true; paintTabs() }
        tabChild = tab("Child (B)") { isParent = false; paintTabs() }
        seg.addView(tabParent, lpm(0, -2, 0, 1f))
        seg.addView(tabChild, lpm(0, -2, 0, 1f))
        card.addView(seg, lpm(top = 8))
        paintTabs()

        card.addView(pill("Login", p.accent, Color.WHITE) { sign(false) }, lpm(top = 18))
        val create = label("Naya account banao", 14f, p.accent, true).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(14), 0, dp(4))
            setOnClickListener { sign(true) }
        }
        card.addView(create)
        msg = label("", 13f, p.bad).apply { gravity = Gravity.CENTER }
        card.addView(msg, lpm(top = 6))

        col.addView(card, lpm(top = 24))
        setContentView(ScrollView(this).apply { setBackgroundColor(p.bg); addView(col) })
    }

    private fun tab(t: String, onClick: () -> Unit) = TextView(this).apply {
        text = t; textSize = 14f; gravity = Gravity.CENTER
        setPadding(dp(8), dp(10), dp(8), dp(10))
        setOnClickListener { onClick() }
    }

    private fun paintTabs() {
        for ((v, sel) in listOf(tabParent to isParent, tabChild to !isParent)) {
            v.background = if (sel) rounded(p.accent, 11) else null
            v.setTextColor(if (sel) Color.WHITE else p.sub)
        }
    }

    private fun sign(create: Boolean) {
        val e = email.text.toString().trim()
        val pw = pass.text.toString()
        if (e.isEmpty() || pw.length < 6) { msg.text = "Email aur 6+ character password daalo"; return }
        msg.setTextColor(p.sub); msg.text = "Please wait..."
        val t = if (create) auth.createUserWithEmailAndPassword(e, pw) else auth.signInWithEmailAndPassword(e, pw)
        t.addOnSuccessListener {
            val role = if (isParent) "parent" else "child"
            Prefs(this).role = role
            go(role)
        }.addOnFailureListener { msg.setTextColor(p.bad); msg.text = it.message ?: "Error" }
    }

    private fun go(role: String) {
        startActivity(Intent(this, if (role == "parent") ParentActivity::class.java else ChildActivity::class.java))
        finish()
    }
}
