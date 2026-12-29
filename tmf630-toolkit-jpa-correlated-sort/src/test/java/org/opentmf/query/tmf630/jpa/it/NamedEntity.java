package org.opentmf.query.tmf630.jpa.it;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** An entity whose JPA name is not its class's name. */
@Entity(name = "Renamed")
@Table(name = "named_entity")
public class NamedEntity {

  @Id private String id;

  public String getId() {
    return id;
  }

  public void setId(String id) {
    this.id = id;
  }
}
