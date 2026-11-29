package net.golistgo.app

import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.functions.functions

class PushOutboxRepository(
    private val client: SupabaseClient = GoListGoSupabase.client
) {
    suspend fun processPending() {
        client.functions.invoke(
            function = "send-push-outbox"
        )
    }
}
