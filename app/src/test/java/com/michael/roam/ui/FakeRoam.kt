package com.michael.roam.ui

import com.michael.roam.engine.RoamApi
import com.michael.roam.model.*
import com.michael.roam.model.Thread
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow

private const val MIN = 60_000L
private const val HOUR = 60 * MIN

/** A group with believable data and no radio. [calls] records what the screens asked for. */
class FakeRoam(
    me: Me, crew: Crew?, radio: RadioStatus, members: List<Member>, chats: Map<ThreadId, List<Message>>,
    places: List<Place> = emptyList(), unread: Map<ThreadId, Int> = emptyMap(),
) : RoamApi {
    val calls = mutableListOf<String>()
    private val chatFlows = chats.mapValues { MutableStateFlow(it.value) }.toMutableMap()

    override val me = MutableStateFlow(me)
    override val crew = MutableStateFlow(crew)
    override val radio = MutableStateFlow(radio)
    override val members = MutableStateFlow(members)
    override val threads = MutableStateFlow(
        chats.map { (id, list) -> Thread(id, members.firstOrNull { it.node == id }?.name ?: crew?.name ?: "Group", list.lastOrNull(), unread[id] ?: 0, false) },
    )
    override val places = MutableStateFlow(places)
    override val settings = MutableStateFlow(Settings())
    override val mySos = MutableStateFlow<MySos?>(null)
    override val crewSos = MutableStateFlow<List<CrewSos>>(emptyList())
    override val request = MutableStateFlow<LocationRequest?>(null)
    override val closeBy = MutableStateFlow<CloseBy?>(null)
    override val lightRequest = MutableStateFlow<LightRequest?>(null)
    override val finding = MutableStateFlow<Finding?>(null)
    override val checkIn = MutableStateFlow<CheckIn?>(null)
    override val reach = MutableStateFlow<List<ReachCell>>(emptyList())
    override val found = MutableStateFlow<List<FoundRadio>>(emptyList())
    override val scanning = MutableStateFlow(false)
    override val samePerson = MutableStateFlow<Pair<Member, Member>?>(null)
    override val sent = MutableSharedFlow<ThreadId>(extraBufferCapacity = 8)
    override val notices = MutableSharedFlow<String>(extraBufferCapacity = 8)

    override fun messages(thread: ThreadId) = chatFlows.getOrPut(thread) { MutableStateFlow(emptyList()) }

    override fun setProfile(name: String, color: Int) { calls += "setProfile $name"; me.value = me.value.copy(name = name, color = color) }
    override fun setStatus(text: String) { calls += "setStatus $text"; me.value = me.value.copy(status = text) }
    override fun setSharing(on: Boolean) { calls += "setSharing $on"; me.value = me.value.copy(sharing = on) }
    override fun changeSettings(change: (Settings) -> Settings) { settings.value = change(settings.value) }
    override fun permissionsChanged() { calls += "permissionsChanged" }
    override fun createCrew(name: String) { calls += "createCrew $name"; crew.value = Crew(name, LINK) }
    override fun joinCrew(link: String): Boolean {
        calls += "joinCrew"
        if (!link.startsWith("https://meshtastic.org/e/")) return false
        crew.value = Crew("Joined", link)
        return true
    }
    override fun leaveCrew() { calls += "leaveCrew"; crew.value = null }
    override fun startScan() { calls += "startScan" }
    override fun stopScan() { calls += "stopScan" }
    override fun connect(address: String) { calls += "connect $address" }
    override fun reconnect() { calls += "reconnect" }
    override fun disconnect() { calls += "disconnect" }
    override fun setUpRadio() { calls += "setUpRadio" }
    override fun setRegion(code: Int) { calls += "setRegion $code" }
    override fun setRadioName() { calls += "setRadioName" }
    override fun setScreenSeconds(seconds: Int) { calls += "setScreenSeconds $seconds" }
    override fun send(thread: ThreadId, text: String, replyToPacket: Long?) { calls += "send $thread $text" }
    override fun react(message: Message, emoji: String) { calls += "react ${message.id}" }
    override fun retry(message: Message) { calls += "retry ${message.id}" }
    override fun delete(message: Message) { calls += "delete ${message.id}" }
    override fun markRead(thread: ThreadId) { calls += "markRead $thread" }
    override fun setMuted(thread: ThreadId, muted: Boolean) { calls += "setMuted $thread $muted" }
    override fun askLocation(node: NodeNum) { calls += "askLocation $node" }
    override fun seek(node: NodeNum?) { calls += "seek $node" }
    override fun askLight(node: NodeNum) { calls += "askLight $node" }
    override fun stopLight() { calls += "stopLight" }
    override fun answerLight(yes: Boolean) { calls += "answerLight $yes"; lightRequest.value = if (yes) lightRequest.value?.copy(accepted = true) else null }
    override fun askEveryone() { calls += "askEveryone" }
    override fun setFinding(node: NodeNum?) { calls += "setFinding $node" }
    override fun startCheckIn() { calls += "startCheckIn" }
    override fun answerCheckIn(ok: Boolean) { calls += "answerCheckIn $ok"; checkIn.value = checkIn.value?.copy(myAnswer = CheckAnswer(ok, System.currentTimeMillis()), answerSent = true) }
    override fun closeCheckIn() { calls += "closeCheckIn"; checkIn.value = null }
    override fun clearReach() { calls += "clearReach"; reach.value = emptyList() }
    override fun mergeMembers(old: NodeNum, new: NodeNum) { calls += "merge $old $new" }
    override fun dismissSamePerson() { samePerson.value = null }
    override fun removeMember(node: NodeNum) { calls += "removeMember $node" }
    override fun addPlace(kind: PlaceKind, name: String, point: GeoPoint, hours: Int?) { calls += "addPlace $kind $name $hours" }
    override fun removePlace(id: Long) { calls += "removePlace $id" }
    override fun startSos() { calls += "startSos"; mySos.value = MySos(System.currentTimeMillis()) }
    override fun endSos() { calls += "endSos"; mySos.value = null }
    override fun respondToSos(node: NodeNum) { calls += "respond $node"; change(node) { it.copy(silenced = true, iAmComing = true) } }
    override fun silenceSos(node: NodeNum) { calls += "silence $node"; change(node) { it.copy(silenced = true) } }
    override fun closeSos(node: NodeNum) { calls += "close $node"; crewSos.value = crewSos.value.filter { it.node != node } }
    override fun setCompass(on: Boolean) { calls += "setCompass $on" }

    private fun change(node: NodeNum, f: (CrewSos) -> CrewSos) { crewSos.value = crewSos.value.map { if (it.node == node) f(it) else it } }

    companion object {
        /** Long enough to be a realistic QR. The key is made up. */
        const val LINK = "https://meshtastic.org/e/?crew=Sugarloaf%20hikers#CicSIAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8gOgIIIBIMCAE4AUADSAFQHmgB"
        const val ANA = 0x7c5a11f0L
        const val DEV = 0x7c5a22b4L
        const val WREN = 0x433d0a18L
        const val LUIS = 0xda621c9cL
        const val THEO = 0x9ea2f3d0L

        private val ready = RadioStatus(LinkState.READY, "Meshtastic_a4c8", 82, false, "2.7.26", 0x1234a4c8L, crewChannelActive = true)

        private fun text(id: Long, thread: ThreadId, from: Member?, ago: Long, text: String) = Message(
            id, 9000 + id, thread, from?.node ?: ready.node!!, from?.name ?: "Michael", from?.color ?: 0, from == null, text, System.currentTimeMillis() - ago,
        )

        /** Six people on the trails south of Wilmington, one of them without a position and one long out of touch. */
        fun hikers(): FakeRoam {
            val now = System.currentTimeMillis()
            fun at(lat: Double, lon: Double, ago: Long, acc: Float? = 8f) = Fix(GeoPoint(lat, lon), now - ago, acc, 6)
            val ana = Member(ANA, "Ana Whitfield", 1, 1, "Heading back", at(34.05290, -77.90470, 40_000), now - 40_000, 64, 88, 0, 7.5f, true)
            val dev = Member(DEV, "Dev", 2, 2, "", at(34.04410, -77.91230, 3 * MIN), now - 2 * MIN, 11, 71, 1, 2f, true)
            val wren = Member(WREN, "Wren Okonkwo-Castellanos", 3, 3, "At the visitor center, saving everyone a table", at(34.04905, -77.90760, 5 * MIN), now - 5 * MIN, 93, null, 0, 9f, true)
            val luis = Member(LUIS, "Luis M", 4, 4, "", at(33.97150, -77.92180, 26 * HOUR, null), now - 26 * HOUR, null, 40, 2, null, true)
            val theo = Member(THEO, "Theo", null, 6, "", null, now - 48 * MIN, null, null, 1, null, false)
            val group = listOf(
                text(1, GROUP, ana, 25 * HOUR, "Parking lot by the marina at 9, bring water"),
                text(2, GROUP, wren, 24 * HOUR + 50 * MIN, "I have a spare filter if anyone needs one"),
                text(3, GROUP, null, 24 * HOUR + 48 * MIN, "Good. I'm bringing the stove").copy(delivery = Delivery.RELAYED),
                text(4, GROUP, dev, 74 * MIN, "Sugarloaf is slow going, sand's really soft today"),
                text(5, GROUP, dev, 73 * MIN, "Boardwalk side is easier").copy(reactions = mapOf("👍" to listOf("Ana Whitfield", "Michael"))),
                text(6, GROUP, ana, 40 * MIN, "Meet at the dune overlook").copy(kind = MessageKind.PLACE, point = GeoPoint(34.0505, -77.9122), placeId = 71),
                text(7, GROUP, null, 22 * MIN, "OK. Ten minutes out").copy(delivery = Delivery.FAILED, problem = "The radio never confirmed this. It may have gone out"),
                text(8, GROUP, wren, 9 * MIN, "Is anyone near the flytrap loop? Someone left a blue jacket on the bench").copy(replyToPacket = 9005),
                text(9, GROUP, null, 4 * MIN, "Got it, picking it up").copy(delivery = Delivery.RELAYED),
            )
            val private = listOf(
                text(20, ANA, ana, 55 * MIN, "Can you check on Theo? His radio's been quiet"),
                text(21, ANA, null, 50 * MIN, "On it").copy(delivery = Delivery.DELIVERED),
            )
            return FakeRoam(
                Me("Michael", 0, "", true, at(34.04870, -77.90740, 5_000, 6f)),
                Crew("Sugarloaf hikers", LINK), ready, listOf(ana, dev, wren, luis, theo),
                mapOf(GROUP to group, ANA to private),
                listOf(
                    Place(71, PlaceKind.MEET, "Dune overlook", GeoPoint(34.0505, -77.9122), ANA, "Ana Whitfield", now - 40 * MIN, now + 3 * HOUR),
                    Place(72, PlaceKind.WARNING, "Washed-out steps", GeoPoint(34.0462, -77.9101), DEV, "Dev", now - 2 * HOUR, now + 22 * HOUR),
                ),
                mapOf(GROUP to 2),
            )
        }

        /** Close together at a show in Wilmington, with the radio lost and messages piling up. */
        fun festival(): FakeRoam {
            val now = System.currentTimeMillis()
            fun at(lat: Double, lon: Double, ago: Long) = Fix(GeoPoint(lat, lon), now - ago, 5f)
            val names = listOf("Jules", "Jo", "Kit", "Marisol", "Big Steve", "Priya", "Sam")
            val status = listOf("Front left of the stage", "At camp", "", "Getting food", "Need a hand", "", "")
            val people = names.mapIndexed { i, n ->
                Member(1000L + i, n, i + 10L, i + 1, status[i], at(34.21300 + i * 0.00042, -77.94400 + (i % 3) * 0.0007, (i + 1) * 4 * MIN), now - (i + 1) * 4 * MIN, 80 - i * 11, 60, 0, 6f, true)
            }
            val chat = listOf(
                text(1, GROUP, people[0], 30 * MIN, "Doors are open"),
                text(2, GROUP, people[1], 28 * MIN, "Coming from camp, 5 min"),
                text(3, GROUP, null, 2 * MIN, "Where's everyone at?").copy(delivery = Delivery.WAITING, packetId = 0),
                text(4, GROUP, null, 1 * MIN, "I'm by the water refill").copy(delivery = Delivery.WAITING, packetId = 0),
            )
            return FakeRoam(
                Me("Michael", 0, "", true, at(34.21310, -77.94370, 4_000)),
                Crew("Greenfield crew", LINK), ready.copy(state = LinkState.LOST), people, mapOf(GROUP to chat),
            )
        }

        fun newUser() = FakeRoam(Me(), null, RadioStatus(), emptyList(), emptyMap())
    }
}
