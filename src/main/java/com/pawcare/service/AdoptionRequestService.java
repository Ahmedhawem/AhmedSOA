package com.pawcare.service;

import com.pawcare.dao.AdoptionListingDao;
import com.pawcare.dao.AdoptionRequestDao;
import com.pawcare.dao.JdbcExecutor;
import com.pawcare.exception.BusinessException;
import com.pawcare.exception.ConflictException;
import com.pawcare.exception.EntityNotFoundException;
import com.pawcare.exception.TransactionException;
import com.pawcare.model.AdoptionListing;
import com.pawcare.model.AdoptionRequest;
import com.pawcare.model.AdoptionRequestStatus;
import com.pawcare.model.AdoptionStatus;
import com.pawcare.model.ModerationStatus;

import java.util.Objects;

/** Creates adoption requests while serializing duplicate requests for each listing. */
public final class AdoptionRequestService {
    private final JdbcExecutor jdbc;
    private final AdoptionListingDao listings;
    private final AdoptionRequestDao requests;

    public AdoptionRequestService(JdbcExecutor jdbc, AdoptionListingDao listings, AdoptionRequestDao requests) {
        this.jdbc = Objects.requireNonNull(jdbc, "jdbc");
        this.listings = Objects.requireNonNull(listings, "listings");
        this.requests = Objects.requireNonNull(requests, "requests");
    }

    /**
     * Creates a PENDING request only for an approved, available listing with no
     * existing PENDING request from this requester. All checks and the insert share
     * one transaction; all DAOs must use this same JdbcExecutor instance.
     */
    public AdoptionRequest createRequest(long listingId, long requesterId, String motivationMessage) {
        AdoptionRequest pendingRequest = new AdoptionRequest(null, listingId, requesterId, motivationMessage,
                AdoptionRequestStatus.PENDING, null, null, null);

        try {
            return jdbc.inTransaction(connection -> {
                AdoptionListing listing = listings.findByIdForUpdate(listingId)
                        .orElseThrow(() -> new EntityNotFoundException("Annonce d'adoption introuvable."));
                if (listing.adoptionStatus() != AdoptionStatus.AVAILABLE
                        || listing.moderationStatus() != ModerationStatus.APPROVED) {
                    throw new ConflictException("Cette annonce n'est pas disponible pour une demande d'adoption.");
                }
                if (requests.existsPendingForListingAndRequester(listingId, requesterId)) {
                    throw new ConflictException("Une demande en attente existe déjà pour cette annonce.");
                }
                return requests.create(pendingRequest);
            });
        } catch (TransactionException failure) {
            // JdbcExecutor wraps callback failures so it can report the transaction
            // outcome. Restore expected business exceptions when rollback completed.
            if (failure.getOutcome() == TransactionException.Outcome.NOT_COMMITTED
                    && failure.getCause() instanceof BusinessException businessFailure) {
                throw businessFailure;
            }
            throw failure;
        }
    }
}
