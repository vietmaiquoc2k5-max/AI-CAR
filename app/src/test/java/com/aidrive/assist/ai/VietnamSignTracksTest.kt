package com.aidrive.assist.ai

import org.junit.Assert.*
import org.junit.Test

class VietnamSignTracksTest {
    private fun box(id:Int=64,left:Float=0f,score:Float=0.9f)=VietnamSignBox(id,score,left,0f,left+10,10f)
    private fun feed(t:VietnamSignTracks, boxes:List<VietnamSignBox>, time:Long, session:Int=1)=t.update(boxes,time,time,session,time)
    @Test fun requiresThreeObservationsAndElapsedSpan() {
        val t=VietnamSignTracks(requiredHits=3,minimumSpanMs=350)
        assertTrue(feed(t,listOf(box()),0).isEmpty())
        assertTrue(feed(t,listOf(box()),200).isEmpty())
        assertEquals(1,feed(t,listOf(box()),400).size)
    }
    @Test fun twoSignsOfSameClassHaveSeparatePersistentIds() {
        val t=VietnamSignTracks(requiredHits=3,minimumSpanMs=350);val boxes=listOf(box(left=0f),box(left=30f))
        feed(t,boxes,0);feed(t,boxes,200)
        val first=feed(t,boxes,400);val next=feed(t,boxes.reversed(),600)
        assertEquals(2,first.map {it.trackId}.toSet().size)
        assertEquals(first.map {it.trackId}.toSet(),next.map {it.trackId}.toSet())
    }
    @Test fun overlappingConflictingLabelsDoNotCreateDuplicateSigns() {
        val t=VietnamSignTracks(requiredHits=3,minimumSpanMs=350);val boxes=listOf(box(),box(65,score=0.8f),box(score=0.7f))
        feed(t,boxes,0);feed(t,boxes,200)
        assertEquals(listOf(64),feed(t,boxes,400).map {it.box.classId})
    }
    @Test fun labelChangesMustConfirmAgain() {
        val t=VietnamSignTracks(requiredHits=3,minimumSpanMs=350);feed(t,listOf(box()),0);feed(t,listOf(box()),200)
        assertTrue(feed(t,listOf(box(65)),400).isEmpty())
        assertTrue(feed(t,listOf(box(65)),600).isEmpty())
        assertEquals(65,feed(t,listOf(box(65)),800).single().box.classId)
    }
    @Test fun missingFrameKeepsEvidenceButNeverPublishesUnobservedBoxes() {
        val t=VietnamSignTracks(requiredHits=3,minimumSpanMs=350);feed(t,listOf(box()),0);feed(t,listOf(box()),200)
        assertTrue(feed(t,emptyList(),400).isEmpty())
        assertEquals(1,feed(t,listOf(box()),600).size)
    }
    @Test fun staleDuplicateOutOfOrderAndLowConfidenceCannotConfirm() {
        val t=VietnamSignTracks(requiredHits=3,minimumSpanMs=350)
        assertTrue(t.update(listOf(box()),0,1501,1,0).isEmpty())
        feed(t,listOf(box()),200)
        repeat(5) {assertTrue(feed(t,listOf(box()),200).isEmpty())}
        assertTrue(feed(t,listOf(box(score=0.54f)),400).isEmpty())
        assertTrue(feed(t,listOf(box(score=Float.NaN)),600).isEmpty())
    }
    @Test fun resetAndOldSessionCannotReviveTrack() {
        val t=VietnamSignTracks(requiredHits=3,minimumSpanMs=350);feed(t,listOf(box()),0);feed(t,listOf(box()),200)
        val old=feed(t,listOf(box()),400).single().trackId
        t.reset(2)
        assertTrue(feed(t,listOf(box()),500,1).isEmpty())
        feed(t,listOf(box()),600,2);feed(t,listOf(box()),800,2)
        val next=feed(t,listOf(box()),1000,2).single().trackId
        assertNotEquals(old,next)
    }
    @Test fun expirationRequiresNewConfirmation() {
        val t=VietnamSignTracks(requiredHits=3,minimumSpanMs=350);feed(t,listOf(box()),0);feed(t,listOf(box()),200);feed(t,listOf(box()),400)
        assertTrue(feed(t,listOf(box()),2000).isEmpty())
    }
    @Test fun movingSmallSignCanConfirmWithoutOverlappingBoxes() {
        val t=VietnamSignTracks(requiredHits=3,minimumSpanMs=350)
        feed(t,listOf(box(left=0f)),0)
        feed(t,listOf(box(left=9f)),200)
        assertEquals(1,feed(t,listOf(box(left=18f)),400).size)
        assertEquals(1,t.metrics.matched)
    }
    @Test fun distantSameClassDoesNotReuseIdentity() {
        val t=VietnamSignTracks(requiredHits=3,minimumSpanMs=350)
        feed(t,listOf(box()),0);feed(t,listOf(box()),200)
        val old=feed(t,listOf(box()),400).single().trackId
        feed(t,listOf(box(left=100f)),600);feed(t,listOf(box(left=100f)),800)
        assertNotEquals(old,feed(t,listOf(box(left=100f)),1000).single().trackId)
    }
    @Test fun defaultTwoStrongObservationsConfirmButWeakConsensusDoesNot() {
        val strong=VietnamSignTracks()
        assertTrue(feed(strong,listOf(box()),0).isEmpty())
        assertEquals(1,feed(strong,listOf(box()),200).size)
        val weak=VietnamSignTracks()
        feed(weak,listOf(box(score=0.60f)),0)
        assertTrue(feed(weak,listOf(box(score=0.60f)),200).isEmpty())
        assertEquals(1,weak.metrics.consensusRejected)
    }
    @Test fun hysteresisNeedsStrongPeakAndIndependentCorroboration() {
        val tracks=VietnamSignTracks(0.40f,2,200,0.60f,0.75f)
        assertTrue(feed(tracks,listOf(box(score=0.50f)),0).isEmpty())
        assertEquals(1,feed(tracks,listOf(box(score=0.79f)),400).size)
        val weak=VietnamSignTracks(0.40f,2,200,0.60f,0.75f)
        feed(weak,listOf(box(score=0.65f)),0)
        assertTrue(feed(weak,listOf(box(score=0.65f)),400).isEmpty())
    }
    @Test fun acceleratingPeripheralSignKeepsIdentityWithoutPublishingPrediction() {
        val t=VietnamSignTracks(requiredHits=3,minimumSpanMs=350)
        feed(t,listOf(box(left=0f)),0)
        feed(t,listOf(box(left=20f)),200)
        val confirmed=feed(t,listOf(box(left=60f)),400).single()
        assertEquals(60f,confirmed.box.left)
        assertEquals(0L,confirmed.firstSeenMs)
        assertTrue(feed(t,emptyList(),600).isEmpty())
    }
    @Test fun shortOcclusionKeepsSpokenIdentityButRequiresFreshConfirmation() {
        val t=VietnamSignTracks(requiredHits=3,minimumSpanMs=350)
        feed(t,listOf(box()),0);feed(t,listOf(box()),200)
        val id=feed(t,listOf(box()),400).single().trackId
        assertTrue(feed(t,listOf(box()),2000).isEmpty())
        feed(t,listOf(box()),2200)
        assertEquals(id,feed(t,listOf(box()),2400).single().trackId)
    }

}

class SignAnnouncementQueueTest {
    private fun sign(id:Long=1,clazz:Int=64,session:Int=1,time:Long=0)=SignAnnouncement(id,clazz,"verified label",session,time)
    @Test fun frameReofferedBeforeEngineStartCannotQueueDuplicateSpeech() {
        val q=SignAnnouncementQueue();q.reset(1)
        q.offer(listOf(sign()),0)
        val requested=q.next(0)!!
        q.offer(listOf(sign(time=50)),50)
        assertTrue(q.started(requested,100));q.finished(500)
        assertNull(q.next(1300))
    }
    @Test fun cooldownBeginsOnStartAndSameTrackDoesNotRepeat() {
        val q=SignAnnouncementQueue();q.reset(1);q.offer(listOf(sign()),0)
        val first=q.next(0)!!;assertTrue(q.started(first,0))
        q.offer(listOf(sign(time=61000)),61000);assertNull(q.next(61000))
    }
    @Test fun newTrackOfSameClassCanSpeakWithoutClassWideCooldown() {
        val q=SignAnnouncementQueue();q.reset(1);q.offer(listOf(sign()),0);q.started(q.next(0)!!,0);q.finished(500)
        q.offer(listOf(sign(2,time=1300)),1300);assertNotNull(q.next(1300))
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
    @Test fun spokenTracksDoNotStarveNewClasses() {
        val q=SignAnnouncementQueue();q.reset(1);q.offer(listOf(sign()),0);q.started(q.next(0)!!,0);q.finished(500)
        q.offer(listOf(sign(time=3000),sign(5,65,time=3000)),3000)
        assertEquals(65,q.next(3000)!!.classId)
    }
    @Test fun brieflyInvisibleConfirmedSignRemainsPendingAndGapStartsAtDone() {
        val q=SignAnnouncementQueue();q.reset(1);q.offer(listOf(sign()),0);q.offer(emptyList(),100)
        val first=q.next(100)!!;assertTrue(q.started(first,100));q.finished(1000)
        q.offer(listOf(sign(2,65,time=1200)),1200);assertNull(q.next(1749));assertNotNull(q.next(1750))
    }
    @Test fun startedTrackIsSuppressedAcrossLongVisibility() {
        val q=SignAnnouncementQueue(gapMs=0);q.reset(1);q.offer(listOf(sign()),0);q.started(q.next(0)!!,0)
        q.offer(listOf(sign(time=90000)),90000);assertNull(q.next(90000));assertEquals(1,q.cooldownRejected)
    }

}
