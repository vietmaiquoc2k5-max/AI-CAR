package com.aidrive.assist.ai

import org.junit.Assert.*
import org.junit.Test

class VietnamSignTracksTest {
    private fun box(id:Int=64,left:Float=0f,score:Float=0.9f)=VietnamSignBox(id,score,left,0f,left+10,10f)
    private fun feed(t:VietnamSignTracks, boxes:List<VietnamSignBox>, time:Long, session:Int=1)=t.update(boxes,time,time,session,time)
    @Test fun requiresThreeObservationsAndElapsedSpan() {
        val t=VietnamSignTracks()
        assertTrue(feed(t,listOf(box()),0).isEmpty())
        assertTrue(feed(t,listOf(box()),200).isEmpty())
        assertEquals(1,feed(t,listOf(box()),400).size)
    }
    @Test fun twoSignsOfSameClassHaveSeparatePersistentIds() {
        val t=VietnamSignTracks();val boxes=listOf(box(left=0f),box(left=30f))
        feed(t,boxes,0);feed(t,boxes,200)
        val first=feed(t,boxes,400);val next=feed(t,boxes.reversed(),600)
        assertEquals(2,first.map {it.trackId}.toSet().size)
        assertEquals(first.map {it.trackId}.toSet(),next.map {it.trackId}.toSet())
    }
    @Test fun overlappingConflictingLabelsDoNotCreateDuplicateSigns() {
        val t=VietnamSignTracks();val boxes=listOf(box(),box(65,score=0.8f),box(score=0.7f))
        feed(t,boxes,0);feed(t,boxes,200)
        assertEquals(listOf(64),feed(t,boxes,400).map {it.box.classId})
    }
    @Test fun labelChangesMustConfirmAgain() {
        val t=VietnamSignTracks();feed(t,listOf(box()),0);feed(t,listOf(box()),200)
        assertTrue(feed(t,listOf(box(65)),400).isEmpty())
        assertTrue(feed(t,listOf(box(65)),600).isEmpty())
        assertEquals(65,feed(t,listOf(box(65)),800).single().box.classId)
    }
    @Test fun missingFramesBreakConfirmationAndNeverExtrapolate() {
        val t=VietnamSignTracks();feed(t,listOf(box()),0);feed(t,listOf(box()),200)
        assertTrue(feed(t,emptyList(),400).isEmpty())
        assertTrue(feed(t,listOf(box()),600).isEmpty())
    }
    @Test fun staleDuplicateOutOfOrderAndLowConfidenceCannotConfirm() {
        val t=VietnamSignTracks()
        assertTrue(t.update(listOf(box()),0,1501,1,0).isEmpty())
        feed(t,listOf(box()),200)
        repeat(5) {assertTrue(feed(t,listOf(box()),200).isEmpty())}
        assertTrue(feed(t,listOf(box(score=0.54f)),400).isEmpty())
        assertTrue(feed(t,listOf(box(score=Float.NaN)),600).isEmpty())
    }
    @Test fun resetAndOldSessionCannotReviveTrack() {
        val t=VietnamSignTracks();feed(t,listOf(box()),0);feed(t,listOf(box()),200)
        val old=feed(t,listOf(box()),400).single().trackId
        t.reset(2)
        assertTrue(feed(t,listOf(box()),500,1).isEmpty())
        feed(t,listOf(box()),600,2);feed(t,listOf(box()),800,2)
        val next=feed(t,listOf(box()),1000,2).single().trackId
        assertNotEquals(old,next)
    }
    @Test fun expirationRequiresNewConfirmation() {
        val t=VietnamSignTracks();feed(t,listOf(box()),0);feed(t,listOf(box()),200);feed(t,listOf(box()),400)
        assertTrue(feed(t,listOf(box()),2000).isEmpty())
    }
}

class SignAnnouncementQueueTest {
    private fun sign(id:Long=1,clazz:Int=64,session:Int=1,time:Long=0)=SignAnnouncement(id,clazz,"verified label",session,time)
    @Test fun cooldownBeginsOnStartAndSameTrackDoesNotRepeat() {
        val q=SignAnnouncementQueue();q.reset(1);q.offer(listOf(sign()),0)
        val first=q.next(0)!!;assertTrue(q.started(first,0))
        q.offer(listOf(sign(time=61000)),61000);assertNull(q.next(61000))
    }
    @Test fun newTrackOfSameClassIsSuppressedForCooldown() {
        val q=SignAnnouncementQueue();q.reset(1);q.offer(listOf(sign()),0);q.started(q.next(0)!!,0)
        q.offer(listOf(sign(2,time=3000)),3000);assertNull(q.next(3000))
        q.offer(listOf(sign(2,time=60000)),60000);assertNotNull(q.next(60000))
    }
    @Test fun stalePendingAndSourceResetCancelSpeech() {
        val q=SignAnnouncementQueue();q.reset(1);q.offer(listOf(sign()),0)
        assertNull(q.next(1501));q.offer(listOf(sign(time=2000)),2000);q.reset(2)
        assertNull(q.next(2000));assertFalse(q.started(sign(),2000))
    }
    @Test fun queueIsBoundedAndTrafficLightsAreExcluded() {
        val q=SignAnnouncementQueue(gapMs=0);q.reset(1)
        q.offer((1L..10).map {sign(it,it.toInt())}+sign(11,54)+sign(12,55),0)
        val items=generateSequence {q.next(0)}.toList()
        assertEquals(3,items.size);assertTrue(items.none {it.classId in listOf(54,55)})
    }
    @Test fun cooldownEntriesDoNotStarveNewClasses() {
        val q=SignAnnouncementQueue();q.reset(1);q.offer(listOf(sign()),0);q.started(q.next(0)!!,0)
        q.offer(listOf(sign(2,time=3000),sign(3,time=3000),sign(4,time=3000),sign(5,65,time=3000)),3000)
        assertEquals(65,q.next(3000)!!.classId)
    }
    @Test fun invisibleSignsAreRemovedAndGapIsEnforced() {
        val q=SignAnnouncementQueue();q.reset(1);q.offer(listOf(sign()),0);q.offer(emptyList(),100)
        assertNull(q.next(100))
        q.offer(listOf(sign(time=200)),200);q.started(q.next(200)!!,200)
        q.offer(listOf(sign(2,65,time=1000)),1000);assertNull(q.next(1000))
    }
}
