package com.secretarrow.fl.core.data.repo

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.secretarrow.fl.core.crypto.CryptoVault
import com.secretarrow.fl.core.data.model.DidKey
import com.secretarrow.fl.core.data.model.WalletAccount
import com.secretarrow.fl.core.rust.FlCoreBridge
import com.secretarrow.fl.core.rust.FlCoreException
import java.util.Base64
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * DataStore-backed [WalletRepository]. Storage layout:
 * - account list: one JSON array under [KEY_ACCOUNTS] (balance cached inline);
 * - active account id: [KEY_ACTIVE_ID], falling back to the first account;
 * - seed phrases: per-account Base64 blobs under "seed_<id>", encrypted at rest
 *   with the Android Keystore via [CryptoVault] — never plain text;
 * - app did:key: one encrypted blob under [KEY_DID], created lazily via the core.
 *
 * No Android UI dependencies: DataStore, vault and bridge are injectable so the
 * class is fully unit-testable with fakes.
 */
@Singleton
class WalletRepositoryImpl
    @Inject
    constructor(
        private val bridge: FlCoreBridge,
        private val vault: CryptoVault,
        private val dataStore: DataStore<Preferences>,
    ) : WalletRepository {
        override val accounts: Flow<List<WalletAccount>> =
            dataStore.data
                .map { prefs -> decodeAccounts(prefs[KEY_ACCOUNTS]) }

        override val activeAccount: Flow<WalletAccount?> =
            dataStore.data
                .map { prefs ->
                    val list = decodeAccounts(prefs[KEY_ACCOUNTS])
                    val activeId = prefs[KEY_ACTIVE_ID]
                    list.firstOrNull { it.id == activeId } ?: list.firstOrNull()
                }

        override suspend fun createWallet(
            name: String,
            words: Int,
        ): WalletAccount {
            val mnemonic = bridge.generateMnemonic(words)
            val address = bridge.importWallet(mnemonic)
            return storeAccount(name, mnemonic, address)
        }

        override suspend fun importWallet(
            name: String,
            mnemonic: String,
        ): WalletAccount {
            if (!bridge.verifyMnemonic(mnemonic)) throw FlCoreException("Invalid recovery phrase")
            val address = bridge.importWallet(mnemonic)
            return storeAccount(name, mnemonic, address)
        }

        override suspend fun setActive(id: String) {
            dataStore.edit { prefs -> prefs[KEY_ACTIVE_ID] = id }
        }

        override suspend fun delete(id: String) {
            dataStore.edit { prefs ->
                prefs[KEY_ACCOUNTS] =
                    json.encodeToString(
                        decodeAccounts(prefs[KEY_ACCOUNTS]).filterNot { it.id == id },
                    )
                prefs.remove(seedKey(id))
                if (prefs[KEY_ACTIVE_ID] == id) prefs.remove(KEY_ACTIVE_ID)
            }
        }

        override suspend fun revealMnemonic(id: String): String {
            val blob =
                dataStore.data.first()[seedKey(id)]
                    ?: throw FlCoreException("No recovery phrase stored for this account")
            return String(vault.decrypt(Base64.getDecoder().decode(blob)), Charsets.UTF_8)
        }

        override suspend fun refreshBalance(id: String): WalletAccount {
            val current = getAccount(id) ?: throw FlCoreException("Account not found")
            val balance = bridge.balance(current.address)
            dataStore.edit { prefs ->
                prefs[KEY_ACCOUNTS] =
                    json.encodeToString(
                        decodeAccounts(prefs[KEY_ACCOUNTS]).map { if (it.id == id) it.copy(balance = balance) else it },
                    )
            }
            return current.copy(balance = balance)
        }

        override suspend fun getAccount(id: String): WalletAccount? =
            dataStore.data
                .first()[KEY_ACCOUNTS]
                ?.let { decodeAccounts(it) }
                ?.firstOrNull { it.id == id }

        override suspend fun did(): DidKey {
            dataStore.data.first()[KEY_DID]?.let { blob ->
                runCatching {
                    json.decodeFromString<DidKey>(String(vault.decrypt(Base64.getDecoder().decode(blob)), Charsets.UTF_8))
                }.getOrNull()?.let { return it }
            }
            val key = bridge.createDid()
            dataStore.edit { prefs ->
                prefs[KEY_DID] =
                    Base64
                        .getEncoder()
                        .encodeToString(vault.encrypt(json.encodeToString(key).toByteArray(Charsets.UTF_8)))
            }
            return key
        }

        /**
         * Persists a new account plus its encrypted seed. The account list JSON and
         * the encrypted blob are written in one atomic [edit] so they can never drift
         * apart. The new account becomes the active one (standard wallet UX).
         */
        private suspend fun storeAccount(
            name: String,
            mnemonic: String,
            address: String,
        ): WalletAccount {
            val encrypted = Base64.getEncoder().encodeToString(vault.encrypt(mnemonic.toByteArray(Charsets.UTF_8)))
            var created: WalletAccount? = null
            dataStore.edit { prefs ->
                val existing = decodeAccounts(prefs[KEY_ACCOUNTS])
                if (existing.any { it.address == address }) throw FlCoreException("This wallet is already on this device")
                val account =
                    WalletAccount(
                        id = UUID.randomUUID().toString(),
                        name = name.trim().ifBlank { "Account ${existing.size + 1}" },
                        address = address,
                        // The core bridge currently exposes only the SS58 address; the
                        // public-key field is reserved for a future payload.
                        publicKeyHex = "",
                        createdAt = System.currentTimeMillis(),
                    )
                prefs[KEY_ACCOUNTS] = json.encodeToString(existing + account)
                prefs[seedKey(account.id)] = encrypted
                prefs[KEY_ACTIVE_ID] = account.id
                created = account
            }
            return created ?: throw FlCoreException("Wallet could not be stored")
        }

        private fun decodeAccounts(raw: String?): List<WalletAccount> = raw?.let { runCatching { json.decodeFromString<List<WalletAccount>>(it) }.getOrNull() } ?: emptyList()

        companion object {
            private val KEY_ACCOUNTS = stringPreferencesKey("wallet_accounts")
            private val KEY_ACTIVE_ID = stringPreferencesKey("wallet_active_id")
            private val KEY_DID = stringPreferencesKey("did_identity")
            private val json = Json { ignoreUnknownKeys = true }

            private fun seedKey(id: String) = stringPreferencesKey("seed_$id")
        }
    }
