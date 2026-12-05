package com.example

import android.app.Application
import com.example.security.DeviceIdentityStore
import com.example.security.KeystoreDeviceIdentityStore
import com.example.vpn.CaithVpnController
import com.google.firebase.firestore.FirebaseFirestore

class CaithVpnApplication : Application() {

    val identityStore: DeviceIdentityStore by lazy {
        KeystoreDeviceIdentityStore(applicationContext)
    }

    val vpnController: CaithVpnController by lazy {
        CaithVpnController(applicationContext)
    }

    val firestore: FirebaseFirestore by lazy {
        FirebaseFirestore.getInstance(getString(R.string.firestore_database_id))
    }
}
