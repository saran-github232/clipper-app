package com.genzlabs.clipperstudio.security

import android.content.Context
import com.genzlabs.clipperstudio.data.db.dao.AuditDao
import com.genzlabs.clipperstudio.data.db.entity.AuditEventEntity
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class AuditLogger @Inject constructor(
    private val auditDao: AuditDao,
    private val keyVault: KeyVault,
    @ApplicationContext private val context: Context,
) {
    suspend fun log(category: String, action: String, status: String, detail: String = "") = withContext(Dispatchers.IO) {
        val secrets = listOfNotNull(
            keyVault.getSecret(KeyVault.KEY_GEMINI_API),
            keyVault.getSecret(KeyVault.KEY_NVIDIA_API),
            keyVault.getSecret(KeyVault.KEY_DRIVE_TOKEN),
            keyVault.getSecret(KeyVault.KEY_IG_TOKEN),
        )
        auditDao.insert(
            AuditEventEntity(
                category = category,
                action = action,
                status = status,
                detailRedacted = SecretRedactor.redact(detail, secrets).take(500),
            ),
        )
    }

    suspend fun exportCsv(): File = withContext(Dispatchers.IO) {
        val events = auditDao.listAll()
        val dir = File(context.cacheDir, "exports").apply { mkdirs() }
        val file = File(dir, "clipper-audit-log.csv")
        val fmt = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US)
        val sb = StringBuilder("id,timestamp,category,action,status,detail\n")
        for (e in events) {
            val escaped = e.detailRedacted.replace("\"", "\"\"")
            sb.append("${e.id},${fmt.format(Date(e.timestamp))},${e.category},${e.action},${e.status},\"$escaped\"\n")
        }
        file.writeText(sb.toString(), Charsets.UTF_8)
        file
    }
}
