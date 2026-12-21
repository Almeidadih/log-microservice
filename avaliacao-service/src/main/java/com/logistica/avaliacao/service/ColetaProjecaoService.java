package com.logistica.avaliacao.service;

import com.logistica.avaliacao.domain.ColetaId;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.r2dbc.core.DatabaseClient;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

import java.time.OffsetDateTime;
import java.util.UUID;

@Service
public class ColetaProjecaoService {

    private static final Logger log = LoggerFactory.getLogger(ColetaProjecaoService.class.getName());

    private final DatabaseClient databaseClient;

    public ColetaProjecaoService(DatabaseClient databaseClient) {
        this.databaseClient = databaseClient;
    }

    /**
     * Mesmo padrão de upsert manual já usado no logistica-service: o id vem
     * pronto do evento (não é gerado pelo banco), então INSERT ... ON
     * CONFLICT é mais direto que configurar Persistable.
     */
    public Mono<Void> upsert(ColetaId id , UUID transportadoraId, String cidade, String uf , OffsetDateTime coletadaEm){
        return databaseClient.sql("""
                INSERT INTO coleta_projetada (id,  transportadora_id ,cidade , uf , coletadaEm)
                VALUES (:id, :transportadoraId, :cidade ,:uf, :coletadaEm)
                ON CONFLICT (id) DO UPDATE
                  SET transportadora_id= EXCLUDED.transportadora_id,
                      cidade  = EXCLUDED.cidade,
                      uf = EXCLUDED.uf ,
                      coletada_em = EXCLUDED.coletada_em
                """)

                .bind("id", id.value())
                .bind("transportadoraId", transportadoraId)
                .bind("cidade" , cidade)
                .bind("uf" ,uf)
                .bind("coletadaEm" , coletadaEm)
                .fetch()
                .rowsUpdated()
                .doOnSuccess(linhas -> log.info("Projeção da coleta {} atualizada ({}/{})", id, cidade,uf))
                .then();
    }
}
